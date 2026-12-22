package io.openems.edge.timedata.rrd4j;

import static io.openems.common.utils.ReflectionUtils.setAttributeViaReflection;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.IntToDoubleFunction;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.rrd4j.core.RrdBackendFactory;
import org.rrd4j.core.RrdMemoryBackendFactory;

import io.openems.common.channel.Unit;
import io.openems.common.types.OpenemsType;
import io.openems.edge.common.channel.Doc;
import io.openems.edge.common.component.OpenemsComponent;
import io.openems.edge.common.test.AbstractDummyOpenemsComponent;
import io.openems.edge.common.test.DummyComponentManager;
import io.openems.edge.timedata.rrd4j.version.Version.CreateDatabaseConfig;
import io.openems.edge.timedata.rrd4j.version.Version3;
import io.openems.edge.timedata.rrd4j.version.Version3Test;
import io.openems.edge.timedata.rrd4j.version.VersionHandler;

public class Rrd4jReadHandlerResendTest {

	private static final Instant START = Instant.parse("2020-01-01T00:00:00Z");
	private static final String RRDB_ID = "rrdbId";

	private final RrdBackendFactory factory = new RrdMemoryBackendFactory();
	private final Version3 version3 = Version3Test.createDummyVersion3();
	private final DummyComponent component = new DummyComponent("comp0");
	private Rrd4jReadHandler readHandler;

	@BeforeEach
	public void setUp() throws Exception {
		final var componentManager = new DummyComponentManager();
		componentManager.addComponent(this.component);

		final var versionHandler = new VersionHandler();
		versionHandler.bindVersion(this.version3);
		final var rrd4jSupplier = new Rrd4jSupplier(this.factory, (address, _) -> address.toString());
		setAttributeViaReflection(rrd4jSupplier, "versionHandler", versionHandler);

		this.readHandler = new Rrd4jReadHandler();
		setAttributeViaReflection(this.readHandler, "componentManager", componentManager);
		setAttributeViaReflection(this.readHandler, "rrd4jSupplier", rrd4jSupplier);
	}

	@Test
	public void testAveragedIntegerChannelInFiveMinuteWindow() throws Exception {
		this.record(DummyComponent.ChannelId.POWER, 5, 12, i -> i * 100 + 0.6);

		// Values are rounded to the type of the Channel
		assertEquals("{00:10=201, 00:15=301}", this.queryResendData(DummyComponent.ChannelId.POWER, 10, 15));
	}

	@Test
	public void testBooleanChannelIsSentAsNumber() throws Exception {
		this.record(DummyComponent.ChannelId.ACTIVE, 5, 12, i -> i % 2);

		assertEquals("{00:10=0, 00:15=1}", this.queryResendData(DummyComponent.ChannelId.ACTIVE, 10, 15));
	}

	@Test
	public void testFloatChannelKeepsDecimals() throws Exception {
		this.record(DummyComponent.ChannelId.TEMPERATURE, 5, 12, i -> i + 0.5);

		assertEquals("{00:10=2.5, 00:15=3.5}", this.queryResendData(DummyComponent.ChannelId.TEMPERATURE, 10, 15));
	}

	@Test
	public void testCumulatedChannelIsSentAtEndOfHour() throws Exception {
		// Large values must not be serialized in scientific notation
		this.record(DummyComponent.ChannelId.ENERGY, 60, 3, i -> 50_000_000 + i);

		assertEquals("{01:55=50000001}", this.queryResendData(DummyComponent.ChannelId.ENERGY, 115, 120));
		assertEquals("{}", this.queryResendData(DummyComponent.ChannelId.ENERGY, 100, 105));
	}

	private void record(DummyComponent.ChannelId channelId, int stepMinutes, int count, IntToDoubleFunction value)
			throws Exception {
		final var channel = this.component.channel(channelId);
		try (var db = this.version3.createNewDb(new CreateDatabaseConfig(//
				RRDB_ID, //
				channel.channelDoc().getUnit(), //
				channel.address().toString(), //
				START.getEpochSecond() - 1, //
				this.factory, //
				null //
		))) {
			final var robin = db.getArchive(0).getRobin(0);
			for (var i = 0; i < count; i++) {
				db.createSample(START.plus(i * stepMinutes, ChronoUnit.MINUTES).getEpochSecond()) //
						.setValues(value.applyAsDouble(i)) //
						.update();
				// RecordWorker overwrites the latest value on subsequent writes
				robin.setValue(robin.getSize() - 1, value.applyAsDouble(i));
			}
		}
	}

	private String queryResendData(DummyComponent.ChannelId channelId, int fromMinute, int toMinute) throws Exception {
		final var address = this.component.channel(channelId).address();
		final var result = new TreeMap<String, String>();
		this.readHandler.queryResendData(RRDB_ID, //
				START.plus(fromMinute, ChronoUnit.MINUTES).atZone(ZoneOffset.UTC), //
				START.plus(toMinute, ChronoUnit.MINUTES).atZone(ZoneOffset.UTC), //
				Set.of(address), true) //
				.forEach((timestamp, values) -> result.put(//
						Instant.ofEpochMilli(timestamp).atZone(ZoneOffset.UTC).toLocalTime().toString(), //
						values.get(address).toString()));
		return result.toString();
	}

	private static class DummyComponent extends AbstractDummyOpenemsComponent<DummyComponent>
			implements OpenemsComponent {

		public enum ChannelId implements io.openems.edge.common.channel.ChannelId {
			POWER(Doc.of(OpenemsType.INTEGER) //
					.unit(Unit.WATT)), //
			ACTIVE(Doc.of(OpenemsType.BOOLEAN)), //
			TEMPERATURE(Doc.of(OpenemsType.FLOAT) //
					.unit(Unit.DEGREE_CELSIUS)), //
			ENERGY(Doc.of(OpenemsType.LONG) //
					.unit(Unit.CUMULATED_WATT_HOURS)); //

			private final Doc doc;

			private ChannelId(Doc doc) {
				this.doc = doc;
			}

			@Override
			public Doc doc() {
				return this.doc;
			}
		}

		public DummyComponent(String id) {
			super(id, //
					OpenemsComponent.ChannelId.values(), //
					ChannelId.values() //
			);
		}

		@Override
		protected DummyComponent self() {
			return this;
		}
	}
}
