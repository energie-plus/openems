package io.openems.edge.victron.battery;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

public class VoltageProtectionTest {

	// 23.0 V min discharge, 28.4 V max charge, 1.0 V hysteresis
	private static VoltageProtection create() {
		return new VoltageProtection(23_000, 28_400, 1_000);
	}

	@Test
	public void testNormalRange() {
		var sut = create();
		sut.update(25_600);
		assertFalse(sut.isDischargeBlocked());
		assertFalse(sut.isChargeBlocked());
	}

	@Test
	public void testDischargeBlockAndRelease() {
		var sut = create();
		sut.update(23_010);
		assertFalse(sut.isDischargeBlocked());
		sut.update(23_000);
		assertTrue(sut.isDischargeBlocked());

		// Voltage recovers, but stays within the hysteresis band
		sut.update(23_990);
		assertTrue(sut.isDischargeBlocked());

		sut.update(24_000);
		assertFalse(sut.isDischargeBlocked());
		assertFalse(sut.isChargeBlocked());
	}

	@Test
	public void testChargeBlockAndRelease() {
		var sut = create();
		sut.update(28_390);
		assertFalse(sut.isChargeBlocked());
		sut.update(28_400);
		assertTrue(sut.isChargeBlocked());

		sut.update(27_410);
		assertTrue(sut.isChargeBlocked());

		sut.update(27_400);
		assertFalse(sut.isChargeBlocked());
		assertFalse(sut.isDischargeBlocked());
	}

	@Test
	public void testMissingVoltageKeepsState() {
		var sut = create();
		sut.update(22_500);
		assertTrue(sut.isDischargeBlocked());
		sut.update(null);
		assertTrue(sut.isDischargeBlocked());
	}

	@Test
	public void testStartBelowMinVoltage() {
		var sut = create();
		sut.update(null);
		assertFalse(sut.isDischargeBlocked());
		sut.update(21_000);
		assertTrue(sut.isDischargeBlocked());
	}
}
