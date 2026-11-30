package io.openems.edge.bridge.http.cycle;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Objects;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.TimeoutException;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

import org.osgi.service.event.Event;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.openems.common.bridge.http.api.BridgeHttp;
import io.openems.common.bridge.http.api.BridgeHttpExecutor;
import io.openems.common.bridge.http.api.EndpointFetcher;
import io.openems.common.bridge.http.api.HttpBridgeService;
import io.openems.common.bridge.http.api.HttpError;
import io.openems.edge.common.event.EdgeEventConstants;

/**
 * Implementation of {@link HttpBridgeCycleService}.
 *
 * <p>
 * <b>Experimental, not for productive use:</b> the request watchdog in this
 * class is covered by unit tests only and has not been tested on a device.
 * Before using it, verify that
 * <ul>
 * <li>a request which hangs on a virtual thread actually recovers after the
 * interrupt; the unit tests use platform threads only
 * <li>Controllers and inverters handle the resulting undefined grid power
 * safely, e.g. with regard to the feed-in limitation
 * </ul>
 */
public class HttpBridgeCycleServiceImpl implements HttpBridgeService, HttpBridgeCycleService {

	/**
	 * Minimum time without a response after which a request is reported as failed.
	 */
	protected static final Duration MIN_WATCHDOG_TIMEOUT = Duration.ofSeconds(30);

	public static class CycleEndpointCountdown {
		private volatile int cycleCount;
		private final CycleEndpoint cycleEndpoint;
		private volatile boolean running = false;

		// Watchdog state; guarded by the monitor of this object
		private long watchdogStart;
		private Duration watchdogTimeout = MIN_WATCHDOG_TIMEOUT;
		private Thread worker = null;
		private boolean aborted = false;

		public CycleEndpointCountdown(CycleEndpoint endpoint) {
			this.cycleCount = endpoint.cycle();
			this.cycleEndpoint = endpoint;
		}

		public CycleEndpoint getCycleEndpoint() {
			return this.cycleEndpoint;
		}

		/**
		 * Resets the current cycle count to the initial cycle count.
		 *
		 * @return this
		 */
		public CycleEndpointCountdown reset() {
			return this.resetTo(this.cycleEndpoint.cycle());
		}

		/**
		 * Resets the current cycle count to the given cycle count.
		 *
		 * @param cycleCount the cycleCount to reset the current cycleCount to
		 * @return this
		 */
		public CycleEndpointCountdown resetTo(int cycleCount) {
			this.cycleCount = cycleCount;
			return this;
		}

		public int getCycleCount() {
			return this.cycleCount;
		}

		/**
		 * Decreases the current cycle count by one.
		 */
		public void decreaseCycleCount() {
			this.cycleCount--;
		}

		public boolean isRunning() {
			return this.running;
		}

		public void setRunning(boolean running) {
			this.running = running;
		}

		private synchronized void onQueued(long now) {
			this.running = true;
			this.aborted = false;
			this.watchdogStart = now;
		}

		private synchronized void onStarted(long now) {
			this.worker = Thread.currentThread();
			this.watchdogStart = now;
		}

		private synchronized void onFinished() {
			this.worker = null;
			this.running = false;
			// The thread is reused by the pool: drop an interrupt of the watchdog
			if (this.aborted) {
				Thread.interrupted();
			}
		}

		private synchronized void setRequestTimeouts(int connectTimeout, int readTimeout) {
			final var timeout = Duration.ofMillis(2 * ((long) connectTimeout + readTimeout));
			this.watchdogTimeout = timeout.compareTo(MIN_WATCHDOG_TIMEOUT) > 0 ? timeout : MIN_WATCHDOG_TIMEOUT;
		}

		private synchronized boolean isAborted() {
			return this.aborted;
		}

		/**
		 * Checks if the request is overdue. If the request was already started, its
		 * thread gets interrupted and its result will be discarded. As long as the
		 * request stays overdue, it is reported once per timeout interval.
		 *
		 * @param now the current monotonic time in nanoseconds
		 * @return the exceeded timeout; null if the request is not overdue
		 */
		private synchronized Duration checkWatchdog(long now) {
			if (!this.running || now - this.watchdogStart < this.watchdogTimeout.toNanos()) {
				return null;
			}
			this.watchdogStart = now;
			if (this.worker != null) {
				this.aborted = true;
				this.worker.interrupt();
			}
			return this.watchdogTimeout;
		}

	}

	private final Logger log = LoggerFactory.getLogger(HttpBridgeCycleServiceImpl.class);

	private final BridgeHttp bridgeHttp;
	private final CycleSubscriber cycleSubscriber;
	private final EndpointFetcher urlFetcher;
	private final BridgeHttpExecutor pool;
	private final LongSupplier nanoTime;

	private final PriorityBlockingQueue<CycleEndpointCountdown> cycleEndpoints = new PriorityBlockingQueue<>(11,
			(e1, e2) -> e1.getCycleCount() - e2.getCycleCount());

	public HttpBridgeCycleServiceImpl(BridgeHttp bridgeHttp, CycleSubscriber cycleSubscriber,
			EndpointFetcher urlFetcher, BridgeHttpExecutor pool) {
		this(bridgeHttp, cycleSubscriber, urlFetcher, pool, System::nanoTime);
	}

	protected HttpBridgeCycleServiceImpl(BridgeHttp bridgeHttp, CycleSubscriber cycleSubscriber,
			EndpointFetcher urlFetcher, BridgeHttpExecutor pool, LongSupplier nanoTime) {
		this.bridgeHttp = bridgeHttp;
		this.cycleSubscriber = cycleSubscriber;
		this.cycleSubscriber.subscribe(this::handleEvent);
		this.urlFetcher = urlFetcher;
		this.pool = pool;
		this.nanoTime = nanoTime;
	}

	@Override
	public void close() throws Exception {
		this.cycleSubscriber.unsubscribe(this::handleEvent);
		this.cycleEndpoints.clear();
	}

	@Override
	public CycleEndpoint subscribeCycle(CycleEndpoint endpoint) {
		Objects.requireNonNull(endpoint, "CycleEndpoint is not allowed to be null!");

		if (!this.cycleEndpoints.offer(new CycleEndpointCountdown(endpoint))) {
			this.log.warn("Unable to add " + endpoint + "!");
			return null;
		}
		return endpoint;
	}

	@Override
	public Collection<CycleEndpoint> removeCycleEndpointIf(Predicate<CycleEndpoint> condition) {
		return new ArrayList<>(this.cycleEndpoints).stream() //
				.filter(t -> condition.test(t.getCycleEndpoint())) //
				.filter(this.cycleEndpoints::remove) //
				.map(CycleEndpointCountdown::getCycleEndpoint) //
				.toList();
	}

	private void handleEvent(Event event) {
		switch (event.getTopic()) {
		// TODO: Execute before TOPIC_CYCLE_BEFORE_PROCESS_IMAGE, like modbus bridge
		case EdgeEventConstants.TOPIC_CYCLE_BEFORE_PROCESS_IMAGE -> {

			if (this.cycleEndpoints.isEmpty()) {
				return;
			}

			this.cycleEndpoints.forEach(this::checkWatchdog);
			this.cycleEndpoints.forEach(CycleEndpointCountdown::decreaseCycleCount);

			while (!this.cycleEndpoints.isEmpty() //
					&& this.cycleEndpoints.peek().getCycleCount() == 0) {
				final var item = this.cycleEndpoints.poll();
				synchronized (item) {
					if (item.isRunning()) {
						this.log.info(
								"Process for " + item.cycleEndpoint + " is still running. Task is not queued twice");
						if (!this.cycleEndpoints.offer(item.resetTo(1))) {
							this.log.info("Unable to re-add " + item + " to queue again.");
						}
						continue;
					}

					item.onQueued(this.nanoTime.getAsLong());
				}
				this.pool.execute(this.createTask(item));

				if (!this.cycleEndpoints.offer(item.reset())) {
					this.log.warn("Unable to add " + item.cycleEndpoint + "!");
				}
			}
		}
		}
	}

	/**
	 * Reports an error to the subscriber if a request is overdue, so that outdated
	 * values do not stay valid. The connect and read timeouts of the request are
	 * not sufficient for this, because they do not cover a request which is never
	 * executed or never resumed.
	 *
	 * @param item the item to check
	 */
	private void checkWatchdog(CycleEndpointCountdown item) {
		final var exceededTimeout = item.checkWatchdog(this.nanoTime.getAsLong());
		if (exceededTimeout == null) {
			return;
		}
		try {
			this.log.warn("No response for " + item.cycleEndpoint + " within " + exceededTimeout.toSeconds() + " s");
			item.getCycleEndpoint().onError().accept(new HttpError.UnknownError(
					new TimeoutException("No response within " + exceededTimeout.toSeconds() + " s")));
		} catch (RuntimeException e) {
			this.log.warn("Error while handling request timeout: " + e.getMessage(), e);
		}
	}

	private Runnable createTask(CycleEndpointCountdown endpointItem) {
		return () -> {
			endpointItem.onStarted(this.nanoTime.getAsLong());
			try {
				final var endpoint = endpointItem.getCycleEndpoint().endpoint().get();
				endpointItem.setRequestTimeouts(endpoint.connectTimeout(), endpoint.readTimeout());
				final var result = this.urlFetcher.fetchEndpoint(endpoint, this.bridgeHttp.getDebugMode(),
						this.bridgeHttp);
				if (!endpointItem.isAborted()) {
					endpointItem.getCycleEndpoint().onResult().accept(result);
				}
			} catch (HttpError e) {
				if (!endpointItem.isAborted()) {
					endpointItem.getCycleEndpoint().onError().accept(e);
				}
			} finally {
				endpointItem.onFinished();
			}
		};
	}

}
