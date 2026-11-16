package io.openems.edge.victron.battery;

/**
 * Voltage protection with hysteresis for batteries without BMS data
 * ({@link BatterySource#VEBUS_STATIC}).
 *
 * <ul>
 * <li>Discharging is blocked when the voltage drops to or below the min
 * discharge voltage, and released when it rises to or above min discharge
 * voltage + hysteresis.
 * <li>Charging is blocked when the voltage rises to or above the max charge
 * voltage, and released when it drops to or below max charge voltage -
 * hysteresis.
 * </ul>
 *
 * <p>
 * A missing voltage keeps the current state.
 */
public class VoltageProtection {

	private final int dischargeMinVoltageMv;
	private final int chargeMaxVoltageMv;
	private final int hysteresisMv;

	private boolean dischargeBlocked = false;
	private boolean chargeBlocked = false;

	/**
	 * Creates a {@link VoltageProtection}.
	 *
	 * @param dischargeMinVoltageMv the min discharge voltage [mV]
	 * @param chargeMaxVoltageMv    the max charge voltage [mV]
	 * @param hysteresisMv          the release hysteresis [mV]
	 */
	public VoltageProtection(int dischargeMinVoltageMv, int chargeMaxVoltageMv, int hysteresisMv) {
		this.dischargeMinVoltageMv = dischargeMinVoltageMv;
		this.chargeMaxVoltageMv = chargeMaxVoltageMv;
		this.hysteresisMv = hysteresisMv;
	}

	/**
	 * Updates the protection state with a new voltage measurement.
	 *
	 * @param voltageMv the battery voltage [mV]; null keeps the current state
	 */
	public void update(Integer voltageMv) {
		if (voltageMv == null) {
			return;
		}

		if (this.dischargeBlocked) {
			if (voltageMv >= this.dischargeMinVoltageMv + this.hysteresisMv) {
				this.dischargeBlocked = false;
			}
		} else if (voltageMv <= this.dischargeMinVoltageMv) {
			this.dischargeBlocked = true;
		}

		if (this.chargeBlocked) {
			if (voltageMv <= this.chargeMaxVoltageMv - this.hysteresisMv) {
				this.chargeBlocked = false;
			}
		} else if (voltageMv >= this.chargeMaxVoltageMv) {
			this.chargeBlocked = true;
		}
	}

	public boolean isDischargeBlocked() {
		return this.dischargeBlocked;
	}

	public boolean isChargeBlocked() {
		return this.chargeBlocked;
	}
}
