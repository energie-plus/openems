package io.openems.edge.victron.battery;

import org.osgi.service.metatype.annotations.AttributeDefinition;
import org.osgi.service.metatype.annotations.ObjectClassDefinition;

@ObjectClassDefinition(//
		name = "Victron Battery", //
		description = "Implements the Victron CANBus Battery.")
public @interface Config {

	@AttributeDefinition(name = "Component-ID", description = "Unique ID of this Component")
	String id() default "battery0";

	@AttributeDefinition(name = "Alias", description = "Human-readable name of this Component; defaults to Component-ID")
	String alias() default "Victron CANBus Battery";

	@AttributeDefinition(name = "Is enabled?", description = "Is this Component enabled?")
	boolean enabled() default true;

	@AttributeDefinition(name = "Modbus-ID", description = "ID of Modbus bridge to Victron Inverter / Same as for the Victron ESS.")
	String modbus_id() default "modbus0";

	@AttributeDefinition(name = "Modbus Unit-ID", description = "Unit-ID of the Modbus service to read from. "
			+ "0 = automatic: 225 (com.victronenergy.battery) for CAN_BMS, 227 (com.victronenergy.vebus) for VEBUS_STATIC.")
	int modbusUnitId() default 0;

	@AttributeDefinition(name = "Victron ESS-ID", description = "ESS-ID to which the batteryinverter is connected to")
	String ess_id() default "ess0";

	@AttributeDefinition(name = "Battery source", description = "CAN_BMS: read all values from the CAN-BMS battery service. "
			+ "VEBUS_STATIC: battery without CAN-BMS; read voltage, current and SoC from the VE.Bus device "
			+ "and use the static values below for capacity and limits.")
	BatterySource batterySource() default BatterySource.CAN_BMS;

	@AttributeDefinition(name = "Capacity [Wh]", description = "VEBUS_STATIC only: nominal battery capacity")
	int capacity() default 0;

	@AttributeDefinition(name = "Max charge current [A]", description = "VEBUS_STATIC only: maximum charge current")
	int chargeMaxCurrent() default 0;

	@AttributeDefinition(name = "Max discharge current [A]", description = "VEBUS_STATIC only: maximum discharge current")
	int dischargeMaxCurrent() default 0;

	@AttributeDefinition(name = "Max charge voltage [V]", description = "VEBUS_STATIC only: maximum charge voltage")
	double chargeMaxVoltage() default 0;

	@AttributeDefinition(name = "Min discharge voltage [V]", description = "VEBUS_STATIC only: minimum discharge voltage")
	double dischargeMinVoltage() default 0;

	@AttributeDefinition(name = "Voltage protection hysteresis [V]", description = "VEBUS_STATIC only: discharging is "
			+ "blocked at min discharge voltage and released at min discharge voltage + hysteresis; charging is "
			+ "blocked at max charge voltage and released at max charge voltage - hysteresis")
	double voltageHysteresis() default 1.0;

	@AttributeDefinition(name = "Debug", description = "Enable debug mode?")
	boolean debugMode() default false;

	String webconsole_configurationFactory_nameHint() default "Victron Battery [{id}]";
}
