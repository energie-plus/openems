package io.openems.edge.bridge.http.cycle;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import io.openems.common.bridge.http.BridgeHttpImpl;
import io.openems.common.bridge.http.api.BridgeHttp;
import io.openems.common.bridge.http.api.BridgeHttpExecutor;
import io.openems.common.bridge.http.api.EndpointFetcher;
import io.openems.common.bridge.http.api.HttpError;
import io.openems.common.bridge.http.api.HttpResponse;
import io.openems.common.bridge.http.time.DelayTimeProvider;
import io.openems.edge.bridge.http.cycle.dummy.DummyCycleSubscriber;

public class HttpBridgeCycleServiceWatchdogTest {

	private static final Duration TIMEOUT = HttpBridgeCycleServiceImpl.MIN_WATCHDOG_TIMEOUT;

	/** Single worker thread, like the production executor. */
	private static class SingleThreadExecutor implements BridgeHttpExecutor {
		private final ExecutorService pool = Executors.newSingleThreadExecutor();

		@Override
		public ScheduledFuture<?> schedule(Runnable task, DelayTimeProvider.Delay.DurationDelay durationDelay) {
			throw new UnsupportedOperationException();
		}

		@Override
		public void execute(Runnable task) {
			this.pool.execute(task);
		}

		@Override
		public boolean isShutdown() {
			return this.pool.isShutdown();
		}

		@Override
		public Map<String, Long> getMetrics() {
			return Map.of();
		}

		@Override
		public void setMaximumPoolSize(int maximumPoolSize) {
		}

		/** Waits until all previously executed tasks are finished. */
		private void awaitIdle() throws Exception {
			this.pool.submit(() -> {
			}).get(5, TimeUnit.SECONDS);
		}

		private boolean isWorkerInterrupted() throws Exception {
			return this.pool.submit(() -> Thread.currentThread().isInterrupted()).get(5, TimeUnit.SECONDS);
		}
	}

	private final AtomicLong nanoTime = new AtomicLong();
	private final List<HttpError> errors = new ArrayList<>();
	private final AtomicInteger results = new AtomicInteger();

	private DummyCycleSubscriber cycleSubscriber;
	private SingleThreadExecutor pool;

	@Before
	public void before() {
		this.cycleSubscriber = new DummyCycleSubscriber();
		this.pool = new SingleThreadExecutor();
	}

	@After
	public void after() {
		this.pool.pool.shutdownNow();
	}

	private HttpBridgeCycleService createService(EndpointFetcher fetcher) {
		return new HttpBridgeCycleServiceImpl(new BridgeHttpImpl(fetcher, this.pool), this.cycleSubscriber, fetcher,
				this.pool, this.nanoTime::get);
	}

	private void subscribe(HttpBridgeCycleService service, String url) {
		service.subscribeEveryCycle(url, t -> this.results.incrementAndGet(), this.errors::add);
	}

	private void elapse(Duration duration) {
		this.nanoTime.addAndGet(duration.toNanos());
	}

	private static EndpointFetcher hangOnce(CountDownLatch started, AtomicInteger calls) {
		return (endpoint, mode, eventRaiser) -> {
			if (calls.incrementAndGet() == 1) {
				started.countDown();
				try {
					new CompletableFuture<Void>().get();
				} catch (Exception e) {
					throw new HttpError.UnknownError(e);
				}
			}
			return HttpResponse.ok("success");
		};
	}

	private static EndpointFetcher hangUninterruptibly(CountDownLatch started, CountDownLatch release) {
		return (endpoint, mode, eventRaiser) -> {
			started.countDown();
			while (release.getCount() > 0) {
				Thread.onSpinWait();
			}
			return HttpResponse.ok("success");
		};
	}

	private static void await(CountDownLatch latch) throws InterruptedException {
		assertTrue(latch.await(5, TimeUnit.SECONDS));
	}

	@Test
	public void testHangingRequestIsAbortedAndRecovers() throws Exception {
		final var started = new CountDownLatch(1);
		this.subscribe(this.createService(hangOnce(started, new AtomicInteger())), "a");

		this.cycleSubscriber.triggerNextCycle();
		await(started);

		// Not overdue yet
		this.elapse(TIMEOUT.minusSeconds(1));
		this.cycleSubscriber.triggerNextCycle();
		assertTrue(this.errors.isEmpty());

		this.elapse(Duration.ofSeconds(1));
		this.cycleSubscriber.triggerNextCycle();
		assertEquals(1, this.errors.size());
		assertTrue(this.errors.get(0).getCause() instanceof TimeoutException);

		// The abort is not reported twice and does not leak into the worker thread
		this.pool.awaitIdle();
		assertFalse(this.pool.isWorkerInterrupted());
		assertEquals(1, this.errors.size());

		this.cycleSubscriber.triggerNextCycle();
		this.pool.awaitIdle();
		assertTrue(this.results.get() > 0);
		assertEquals(1, this.errors.size());
	}

	@Test
	public void testUninterruptibleRequestIsReportedRepeatedlyAndLateResultDiscarded() throws Exception {
		final var started = new CountDownLatch(1);
		final var release = new CountDownLatch(1);
		this.subscribe(this.createService(hangUninterruptibly(started, release)), "a");

		this.cycleSubscriber.triggerNextCycle();
		await(started);

		for (var i = 1; i <= 3; i++) {
			this.elapse(TIMEOUT);
			this.cycleSubscriber.triggerNextCycle();
			this.cycleSubscriber.triggerNextCycle();
			assertEquals(i, this.errors.size());
		}

		release.countDown();
		this.pool.awaitIdle();
		assertEquals(0, this.results.get());
		assertFalse(this.pool.isWorkerInterrupted());
	}

	@Test
	public void testRequestQueuedBehindHangingRequestIsReported() throws Exception {
		final var started = new CountDownLatch(1);
		final var release = new CountDownLatch(1);
		final var service = this.createService(hangUninterruptibly(started, release));
		this.subscribe(service, "a");
		this.subscribe(service, "b");

		this.cycleSubscriber.triggerNextCycle();
		await(started);

		this.elapse(TIMEOUT);
		this.cycleSubscriber.triggerNextCycle();
		assertEquals(2, this.errors.size());

		// The queued request was not started and therefore still gets executed; the
		// late result of the hanging request is discarded
		release.countDown();
		this.pool.awaitIdle();
		assertEquals(1, this.results.get());
	}

	@Test
	public void testLongRequestTimeoutsExtendTheWatchdog() throws Exception {
		final var started = new CountDownLatch(1);
		final var service = this.createService(hangOnce(started, new AtomicInteger()));
		final var endpoint = BridgeHttp.create("a").setConnectTimeout(5_000).setReadTimeout(40_000).build();
		service.subscribeCycle(1, endpoint, t -> this.results.incrementAndGet(), this.errors::add);

		this.cycleSubscriber.triggerNextCycle();
		await(started);

		this.elapse(Duration.ofSeconds(89));
		this.cycleSubscriber.triggerNextCycle();
		assertTrue(this.errors.isEmpty());

		this.elapse(Duration.ofSeconds(1));
		this.cycleSubscriber.triggerNextCycle();
		assertEquals(1, this.errors.size());
	}

	@Test
	public void testLongIntervalIsNotOverdue() throws Exception {
		final var service = this.createService((endpoint, mode, eventRaiser) -> HttpResponse.ok("success"));
		service.subscribeCycle(5, "a", t -> this.results.incrementAndGet(), this.errors::add);

		for (var i = 0; i < 10; i++) {
			this.cycleSubscriber.triggerNextCycle();
			this.pool.awaitIdle();
			this.elapse(TIMEOUT.multipliedBy(2));
		}
		assertEquals(2, this.results.get());
		assertTrue(this.errors.isEmpty());
	}

	@Test
	public void testFailingErrorHandlerDoesNotAffectOtherEndpoints() throws Exception {
		final var started = new CountDownLatch(1);
		final var release = new CountDownLatch(1);
		final var service = this.createService(hangUninterruptibly(started, release));
		service.subscribeEveryCycle("a", t -> {
		}, e -> {
			throw new IllegalStateException("expected by test");
		});
		this.subscribe(service, "b");

		this.cycleSubscriber.triggerNextCycle();
		await(started);
		this.elapse(TIMEOUT);
		this.cycleSubscriber.triggerNextCycle();

		assertEquals(1, this.errors.size());
		assertNotNull(this.errors.get(0).getCause());
		release.countDown();
	}

}
