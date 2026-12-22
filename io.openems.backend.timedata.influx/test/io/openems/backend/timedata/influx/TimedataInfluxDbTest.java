package io.openems.backend.timedata.influx;

import static io.openems.common.utils.ReflectionUtils.setAttributeViaReflection;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.google.gson.JsonPrimitive;
import com.influxdb.client.write.Point;

import io.openems.common.jsonrpc.notification.AggregatedDataNotification;
import io.openems.common.jsonrpc.notification.ResendDataNotification;
import io.openems.common.oem.DummyOpenemsBackendOem;
import io.openems.common.types.DataTable;
import io.openems.shared.influxdb.InfluxConnector;

public class TimedataInfluxDbTest {

	private static final long TIMESTAMP = 1577836800000L;

	private final InfluxConnector influxConnector = mock(InfluxConnector.class);

	@Test
	public void testResendDataIsWrittenWithOriginalTimestamp() throws Exception {
		final var sut = this.createTimedata(false);

		sut.write("edge5", new ResendDataNotification(createData(123)));

		final var point = ArgumentCaptor.forClass(Point.class);
		verify(this.influxConnector).write(point.capture());
		assertEquals("data,edge=5 ess0/ActivePower=123i 1577836800000", point.getValue().toLineProtocol());
	}

	@Test
	public void testResendDataDoesNotSuppressAggregatedData() throws Exception {
		final var sut = this.createTimedata(false);

		sut.write("edge5", new ResendDataNotification(createData(123)));
		sut.write("edge5", new AggregatedDataNotification(createData(456)));

		final var points = ArgumentCaptor.forClass(Point.class);
		verify(this.influxConnector, times(2)).write(points.capture());
		assertEquals("data,edge=5 ess0/ActivePower=456i 1577836800000", points.getValue().toLineProtocol());
	}

	@Test
	public void testResendDataIsIgnoredInReadOnlyMode() throws Exception {
		final var sut = this.createTimedata(true);

		sut.write("edge5", new ResendDataNotification(createData(123)));

		verify(this.influxConnector, never()).write(any(Point.class));
	}

	private TimedataInfluxDb createTimedata(boolean isReadOnly) throws Exception {
		final var config = mock(Config.class);
		when(config.isReadOnly()).thenReturn(isReadOnly);
		when(config.measurement()).thenReturn("data");

		final var sut = new TimedataInfluxDb();
		setAttributeViaReflection(sut, "config", config);
		setAttributeViaReflection(sut, "oem", new DummyOpenemsBackendOem());
		setAttributeViaReflection(sut, "influxConnector", this.influxConnector);
		setAttributeViaReflection(sut, "timeFilter", TimeFilter.from(null, null));
		setAttributeViaReflection(sut, "channelFilter", ChannelFilter.from(new String[0], new String[0]));
		return sut;
	}

	private static DataTable createData(int value) {
		final var data = new DataTable();
		data.put(TIMESTAMP, "ess0/ActivePower", new JsonPrimitive(value));
		return data;
	}
}
