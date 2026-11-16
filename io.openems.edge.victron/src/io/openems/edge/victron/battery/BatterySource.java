package io.openems.edge.victron.battery;

/**
 * Defines where the {@link VictronBatteryImpl} gets its battery data from.
 */
public enum BatterySource {
	/**
	 * A battery with CAN-BMS, published by the GX device as
	 * com.victronenergy.battery (Modbus Unit-ID 225 by default). All values,
	 * including capacity and charge/discharge limits, are read from the BMS.
	 */
	CAN_BMS,

	/**
	 * A battery without CAN-BMS. Voltage, current and SoC are read from the VE.Bus
	 * inverter/charger (com.victronenergy.vebus, Modbus Unit-ID 227 by default);
	 * capacity and charge/discharge limits are taken from the static values of the
	 * configuration.
	 */
	VEBUS_STATIC;
}
