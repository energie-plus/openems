package io.openems.edge.victron.batteryinverter;

import static io.openems.edge.victron.batteryinverter.VictronBatteryInverterImpl.calculateInverterMaxChargePower;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

public class VictronBatteryInverterLimitsTest {

	@Test
	public void testDvccVoltageAndCurrentLimited() {
		// DVCC 28V * 30A
		assertEquals(840, calculateInverterMaxChargePower(28, 30, 27, 26));
	}

	@Test
	public void testDvccVoltageNotLimitedUsesBatteryChargeMaxVoltage() {
		// "Limit managed battery charge voltage" disabled -> register 2710 = 0
		assertEquals(840, calculateInverterMaxChargePower(0, 30, 28, 26));
	}

	@Test
	public void testDvccVoltageNotLimitedFallsBackToBatteryVoltage() {
		assertEquals(780, calculateInverterMaxChargePower(0, 30, null, 26));
		assertEquals(780, calculateInverterMaxChargePower(0, 30, 0, 26));
	}

	@Test
	public void testDvccVoltageNotLimitedWithoutBatteryValues() {
		assertNull(calculateInverterMaxChargePower(0, 30, null, null));
	}

	@Test
	public void testDvccCurrentNotLimited() {
		// "Limit charge current" disabled -> register 2705 = -1
		assertEquals(Integer.MAX_VALUE, calculateInverterMaxChargePower(0, -1, 28, 26));
		assertEquals(Integer.MAX_VALUE, calculateInverterMaxChargePower(28, -1, 28, 26));
	}

	@Test
	public void testDvccCurrentZeroBlocksCharging() {
		assertEquals(0, calculateInverterMaxChargePower(28, 0, 28, 26));
	}

	@Test
	public void testMissingRegisters() {
		assertNull(calculateInverterMaxChargePower(null, 30, 28, 26));
		assertNull(calculateInverterMaxChargePower(28, null, 28, 26));
	}
}
