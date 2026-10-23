package io.openems.edge.controller.ess.socreserveestimator;

import static io.openems.common.channel.Unit.NONE;
import static io.openems.common.channel.Unit.PERCENT;
import static io.openems.common.channel.Unit.WATT_HOURS;
import static io.openems.common.types.OpenemsType.INTEGER;
import static io.openems.common.types.OpenemsType.LONG;

import io.openems.common.channel.Level;
import io.openems.edge.common.channel.Doc;
import io.openems.edge.common.channel.IntegerReadChannel;
import io.openems.edge.common.channel.LongReadChannel;
import io.openems.edge.common.channel.StateChannel;
import io.openems.edge.common.channel.value.Value;
import io.openems.edge.common.component.OpenemsComponent;
import io.openems.edge.controller.api.Controller;

public interface ControllerEssSocReserveEstimator extends Controller, OpenemsComponent {

	public enum ChannelId implements io.openems.edge.common.channel.ChannelId {

		/**
		 * Energy that needs to stay reserved for own consumption until the reserve
		 * window ends, including safety margin and End-SoC Reserve.
		 */
		REQUIRED_RESERVE_ENERGY(Doc.of(INTEGER) //
				.unit(WATT_HOURS) //
				.text("Energy that needs to stay reserved for own consumption, incl. safety margin and End-SoC Reserve")), //

		/**
		 * The dynamically calculated Min-SoC, converted from
		 * {@link #REQUIRED_RESERVE_ENERGY} via the Ess capacity and clamped to the
		 * configured range.
		 */
		CALCULATED_MIN_SOC(Doc.of(INTEGER) //
				.unit(PERCENT) //
				.text("Dynamically calculated minimum State-of-Charge reserve")), //

		/**
		 * Point in time (epoch millis) up to which the reserve is calculated, i.e.
		 * when PV production is expected to cover consumption again.
		 */
		RESERVE_HORIZON(Doc.of(LONG) //
				.unit(NONE) //
				.text("Point in time (epoch millis) up to which the reserve is calculated")), //

		/**
		 * Number of quarters within the reserve window without a consumption
		 * forecast value. These quarters are skipped in the energy balance.
		 */
		MISSING_CONSUMPTION_QUARTERS(Doc.of(INTEGER) //
				.unit(NONE) //
				.text("Number of quarters within the reserve window without a consumption forecast value")), //

		/**
		 * Number of quarters within the reserve window without a production forecast
		 * value. Production is assumed to be zero in these quarters.
		 */
		MISSING_PRODUCTION_QUARTERS(Doc.of(INTEGER) //
				.unit(NONE) //
				.text("Number of quarters within the reserve window without a production forecast value")), //

		/**
		 * Set if the Ess capacity is not available. The Min-SoC is set to the upper
		 * clamp limit.
		 */
		ESS_CAPACITY_MISSING(Doc.of(Level.WARNING) //
				.text("Ess capacity is not available, Min-SoC set to the upper clamp limit")), //

		/**
		 * Set if the consumption forecast is not available at all. The Min-SoC is set
		 * to the upper clamp limit.
		 */
		CONSUMPTION_PREDICTION_MISSING(Doc.of(Level.WARNING) //
				.text("Consumption forecast is not available, Min-SoC set to the upper clamp limit")), //

		/**
		 * Set if the production forecast is not available at all. No production is
		 * assumed up to the configured fallback horizon time.
		 */
		PRODUCTION_PREDICTION_MISSING(Doc.of(Level.WARNING) //
				.text("Production forecast is not available, no production assumed until the fallback horizon time")), //

		/**
		 * Set if single quarters of the consumption or production forecast are
		 * missing within the reserve window. See
		 * {@link #MISSING_CONSUMPTION_QUARTERS} and
		 * {@link #MISSING_PRODUCTION_QUARTERS}.
		 */
		PREDICTION_VALUES_MISSING(Doc.of(Level.WARNING) //
				.text("Single quarters of the consumption or production forecast are missing")), //

		/**
		 * Set if the forecasts contain no production surplus within the next 24
		 * hours, e.g. on overcast days. The reserve then covers the whole 24 hours.
		 * This is a valid result, not a data problem.
		 */
		NO_RECHARGE_EXPECTED(Doc.of(Level.INFO) //
				.text("No production surplus forecasted within 24h, reserve covers the whole 24h")), //

		/**
		 * Set if the calculated Min-SoC was outside the configured clamp range and
		 * had to be adjusted.
		 */
		MIN_SOC_CLAMPED(Doc.of(Level.INFO) //
				.text("Calculated Min-SoC was outside the configured clamp range and had to be adjusted")); //

		private final Doc doc;

		private ChannelId(Doc doc) {
			this.doc = doc;
		}

		@Override
		public Doc doc() {
			return this.doc;
		}
	}

	/**
	 * Gets the Channel for {@link ChannelId#REQUIRED_RESERVE_ENERGY}.
	 *
	 * @return the Channel
	 */
	public default IntegerReadChannel getRequiredReserveEnergyChannel() {
		return this.channel(ChannelId.REQUIRED_RESERVE_ENERGY);
	}

	/**
	 * Gets the required reserve energy in [Wh]. See
	 * {@link ChannelId#REQUIRED_RESERVE_ENERGY}.
	 *
	 * @return the Channel {@link Value}
	 */
	public default Value<Integer> getRequiredReserveEnergy() {
		return this.getRequiredReserveEnergyChannel().value();
	}

	/**
	 * Internal method to set the 'nextValue' on
	 * {@link ChannelId#REQUIRED_RESERVE_ENERGY} Channel.
	 *
	 * @param value the next value
	 */
	public default void _setRequiredReserveEnergy(Integer value) {
		this.getRequiredReserveEnergyChannel().setNextValue(value);
	}

	/**
	 * Gets the Channel for {@link ChannelId#CALCULATED_MIN_SOC}.
	 *
	 * @return the Channel
	 */
	public default IntegerReadChannel getCalculatedMinSocChannel() {
		return this.channel(ChannelId.CALCULATED_MIN_SOC);
	}

	/**
	 * Gets the dynamically calculated Min-SoC in [%]. See
	 * {@link ChannelId#CALCULATED_MIN_SOC}.
	 *
	 * @return the Channel {@link Value}
	 */
	public default Value<Integer> getCalculatedMinSoc() {
		return this.getCalculatedMinSocChannel().value();
	}

	/**
	 * Internal method to set the 'nextValue' on
	 * {@link ChannelId#CALCULATED_MIN_SOC} Channel.
	 *
	 * @param value the next value
	 */
	public default void _setCalculatedMinSoc(Integer value) {
		this.getCalculatedMinSocChannel().setNextValue(value);
	}

	/**
	 * Gets the Channel for {@link ChannelId#RESERVE_HORIZON}.
	 *
	 * @return the Channel
	 */
	public default LongReadChannel getReserveHorizonChannel() {
		return this.channel(ChannelId.RESERVE_HORIZON);
	}

	/**
	 * Internal method to set the 'nextValue' on {@link ChannelId#RESERVE_HORIZON}
	 * Channel.
	 *
	 * @param value the next value
	 */
	public default void _setReserveHorizon(Long value) {
		this.getReserveHorizonChannel().setNextValue(value);
	}

	/**
	 * Internal method to set the 'nextValue' on
	 * {@link ChannelId#MISSING_CONSUMPTION_QUARTERS} Channel.
	 *
	 * @param value the next value
	 */
	public default void _setMissingConsumptionQuarters(Integer value) {
		this.channel(ChannelId.MISSING_CONSUMPTION_QUARTERS).setNextValue(value);
	}

	/**
	 * Internal method to set the 'nextValue' on
	 * {@link ChannelId#MISSING_PRODUCTION_QUARTERS} Channel.
	 *
	 * @param value the next value
	 */
	public default void _setMissingProductionQuarters(Integer value) {
		this.channel(ChannelId.MISSING_PRODUCTION_QUARTERS).setNextValue(value);
	}

	/**
	 * Internal method to set the 'nextValue' on
	 * {@link ChannelId#ESS_CAPACITY_MISSING} Channel.
	 *
	 * @param value the next value
	 */
	public default void _setEssCapacityMissing(boolean value) {
		this.channel(ChannelId.ESS_CAPACITY_MISSING).setNextValue(value);
	}

	/**
	 * Internal method to set the 'nextValue' on
	 * {@link ChannelId#CONSUMPTION_PREDICTION_MISSING} Channel.
	 *
	 * @param value the next value
	 */
	public default void _setConsumptionPredictionMissing(boolean value) {
		this.channel(ChannelId.CONSUMPTION_PREDICTION_MISSING).setNextValue(value);
	}

	/**
	 * Internal method to set the 'nextValue' on
	 * {@link ChannelId#PRODUCTION_PREDICTION_MISSING} Channel.
	 *
	 * @param value the next value
	 */
	public default void _setProductionPredictionMissing(boolean value) {
		this.channel(ChannelId.PRODUCTION_PREDICTION_MISSING).setNextValue(value);
	}

	/**
	 * Internal method to set the 'nextValue' on
	 * {@link ChannelId#PREDICTION_VALUES_MISSING} Channel.
	 *
	 * @param value the next value
	 */
	public default void _setPredictionValuesMissing(boolean value) {
		this.channel(ChannelId.PREDICTION_VALUES_MISSING).setNextValue(value);
	}

	/**
	 * Internal method to set the 'nextValue' on
	 * {@link ChannelId#NO_RECHARGE_EXPECTED} Channel.
	 *
	 * @param value the next value
	 */
	public default void _setNoRechargeExpected(boolean value) {
		this.channel(ChannelId.NO_RECHARGE_EXPECTED).setNextValue(value);
	}

	/**
	 * Internal method to set the 'nextValue' on {@link ChannelId#MIN_SOC_CLAMPED}
	 * Channel.
	 *
	 * @param value the next value
	 */
	public default void _setMinSocClamped(boolean value) {
		this.channel(ChannelId.MIN_SOC_CLAMPED).setNextValue(value);
	}

	/**
	 * Gets the Channel for {@link ChannelId#MIN_SOC_CLAMPED}.
	 *
	 * @return the Channel
	 */
	public default StateChannel getMinSocClampedChannel() {
		return this.channel(ChannelId.MIN_SOC_CLAMPED);
	}

}
