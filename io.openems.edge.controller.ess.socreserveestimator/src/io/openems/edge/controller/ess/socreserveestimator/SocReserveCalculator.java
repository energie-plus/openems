package io.openems.edge.controller.ess.socreserveestimator;

import static io.openems.edge.common.type.QuarterlyValues.streamQuartersExclusive;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;

import io.openems.edge.predictor.api.prediction.Prediction;

/**
 * Pure calculation core for {@link ControllerEssSocReserveEstimatorImpl}.
 *
 * <p>
 * Has no dependency on OSGi, {@code Ess} or {@code PredictorManager} - inputs
 * are plain {@link Prediction} objects and primitive config values, so it can
 * be unit-tested in isolation.
 *
 * <p>
 * Missing input data always errs towards a higher reserve: own consumption has
 * priority over everything the reserve is protecting against.
 */
public class SocReserveCalculator {

	/** How far into the future the forecasts are evaluated. */
	private static final long FORECAST_WINDOW_HOURS = 24;
	private static final Duration QUARTER = Duration.ofMinutes(15);
	private static final double HOURS_PER_QUARTER = 0.25;

	/**
	 * Result of {@link SocReserveCalculator#calculate}.
	 *
	 * @param requiredReserveEnergyWh      energy that needs to stay reserved
	 *                                     [Wh], including safety margin and
	 *                                     End-SoC Reserve
	 * @param calculatedMinSocPercent      {@code requiredReserveEnergyWh}
	 *                                     converted to a percentage of the Ess
	 *                                     capacity, clamped
	 * @param horizon                      point in time up to which the reserve
	 *                                     is calculated
	 * @param essCapacityMissing           the Ess capacity was not available; the
	 *                                     result is the upper clamp limit
	 * @param consumptionPredictionMissing the consumption forecast was empty; the
	 *                                     result is the upper clamp limit
	 * @param productionPredictionMissing  the production forecast was empty; no
	 *                                     production was assumed up to the
	 *                                     fallback horizon time
	 * @param noRechargeExpected           the forecasts contain no production
	 *                                     surplus within the forecast window, so
	 *                                     the reserve covers the whole window
	 * @param missingConsumptionQuarters   number of quarters within the reserve
	 *                                     window without a consumption value;
	 *                                     these are skipped in the energy balance
	 * @param missingProductionQuarters    number of quarters within the reserve
	 *                                     window without a production value;
	 *                                     production is assumed to be zero there
	 * @param clamped                      the raw calculated value was outside
	 *                                     the clamp range and had to be adjusted
	 */
	public record Result(//
			int requiredReserveEnergyWh, //
			int calculatedMinSocPercent, //
			Instant horizon, //
			boolean essCapacityMissing, //
			boolean consumptionPredictionMissing, //
			boolean productionPredictionMissing, //
			boolean noRechargeExpected, //
			int missingConsumptionQuarters, //
			int missingProductionQuarters, //
			boolean clamped) {

		/**
		 * Whether single quarters of a forecast were missing within the reserve
		 * window.
		 *
		 * @return true if any quarter was missing
		 */
		public boolean predictionValuesMissing() {
			return this.missingConsumptionQuarters > 0 || this.missingProductionQuarters > 0;
		}

		private static Result failSafe(Instant now, int clampHighPercent, boolean essCapacityMissing,
				boolean consumptionPredictionMissing) {
			return new Result(0, clampHighPercent, now, essCapacityMissing, consumptionPredictionMissing, false,
					false, 0, 0, false);
		}
	}

	private SocReserveCalculator() {
	}

	/**
	 * Calculates the dynamic Min-SoC reserve.
	 *
	 * @param consumption             the consumption forecast
	 * @param production              the production forecast
	 * @param now                     the current point in time
	 * @param minimumDeficitDuration  how long forecasted production must stay
	 *                                below consumption before a subsequent
	 *                                surplus counts as the horizon (see
	 *                                {@link #findHorizon}); not applied to a
	 *                                deficit already in progress right now
	 * @param minimumSurplusDuration  how long forecasted production must cover
	 *                                consumption to count as the horizon
	 * @param fallbackHorizonTime     local time used as horizon if the production
	 *                                forecast is not available at all
	 * @param zone                    the zone {@code fallbackHorizonTime} is
	 *                                interpreted in
	 * @param safetyMargin            extra fraction added on top of the
	 *                                forecasted energy need (0.1 = +10%)
	 * @param endSocReservePercent    fixed minimum SoC that should remain at the
	 *                                horizon itself [%]
	 * @param capacityWh              the Ess capacity [Wh]; zero or negative if
	 *                                not available
	 * @param clampLowPercent         lower bound for the result [%]
	 * @param clampHighPercent        upper bound for the result [%]
	 * @return the {@link Result}
	 */
	public static Result calculate(Prediction consumption, Prediction production, Instant now,
			Duration minimumDeficitDuration, Duration minimumSurplusDuration, LocalTime fallbackHorizonTime,
			ZoneId zone, double safetyMargin, int endSocReservePercent, int capacityWh, int clampLowPercent,
			int clampHighPercent) {
		// Without capacity or consumption forecast there is no meaningful result:
		// protect everything for own consumption.
		if (capacityWh <= 0) {
			return Result.failSafe(now, clampHighPercent, true, false);
		}
		if (isEmpty(consumption)) {
			return Result.failSafe(now, clampHighPercent, false, true);
		}

		var productionPredictionMissing = isEmpty(production);
		var horizonFound = true;
		final Instant horizon;
		if (productionPredictionMissing) {
			horizon = nextOccurrenceOf(fallbackHorizonTime, now, zone);
		} else {
			var windowEnd = now.plus(FORECAST_WINDOW_HOURS, ChronoUnit.HOURS);
			var found = findHorizon(consumption, production, now, windowEnd, minimumDeficitDuration,
					minimumSurplusDuration);
			horizonFound = found != null;
			horizon = horizonFound ? found : windowEnd;
		}

		var requiredWh = 0.0;
		var missingConsumptionQuarters = 0;
		var missingProductionQuarters = 0;
		for (var t : streamQuartersExclusive(now, horizon).toList()) {
			var consumptionValue = consumption.getAt(t);
			if (consumptionValue == null) {
				missingConsumptionQuarters++;
				continue;
			}
			var productionValue = productionPredictionMissing ? Integer.valueOf(0) : production.getAt(t);
			if (productionValue == null) {
				missingProductionQuarters++;
				productionValue = 0;
			}
			requiredWh += Math.max(0, consumptionValue - productionValue) * HOURS_PER_QUARTER;
		}

		// Without any deficit (surplus all the way) there is nothing to recharge.
		var noRechargeExpected = !horizonFound && requiredWh > 0;

		var endSocReserveWh = endSocReservePercent / 100.0 * capacityWh;
		var reserveWh = requiredWh * (1 + safetyMargin) + endSocReserveWh;

		var rawMinSocPercent = (int) Math.round(reserveWh / capacityWh * 100);
		var minSocPercent = Math.max(clampLowPercent, Math.min(clampHighPercent, rawMinSocPercent));
		var clamped = minSocPercent != rawMinSocPercent;

		return new Result((int) Math.round(reserveWh), minSocPercent, horizon, false, false,
				productionPredictionMissing, noRechargeExpected, missingConsumptionQuarters,
				missingProductionQuarters, clamped);
	}

	/**
	 * Finds the start of the next production surplus (forecasted production at
	 * or above forecasted consumption) that lasts at least
	 * {@code minimumSurplusDuration}, after a qualifying deficit. From that point
	 * on the Ess is expected to stop discharging for own consumption.
	 *
	 * <p>
	 * A deficit qualifies in one of two ways:
	 * <ul>
	 * <li>It is already in progress at {@code now} (the very first quarter
	 * examined is a deficit) - accepted immediately, no duration required. If it
	 * is already a deficit right now, that is simply the current state, not
	 * something to second-guess.
	 * <li>It starts only after the search has begun (i.e. there is a surplus at
	 * {@code now}) - only accepted once it has lasted at least
	 * {@code minimumDeficitDuration}, so a brief daytime dip (e.g. a passing
	 * thunderstorm) cannot be mistaken for nightfall.
	 * </ul>
	 * Earlier approaches that were rejected:
	 * <ul>
	 * <li>Searching from {@code now} for the first surplus trivially resolves to
	 * right now on a sunny afternoon, ignoring the coming night entirely.
	 * <li>Anchoring the search to a fixed pre-dawn clock time breaks when
	 * {@code now} falls shortly after that anchor but still before sunrise: the
	 * horizon then jumps a full day ahead.
	 * <li>A fixed production threshold (e.g. 1 kW) instead of comparing with
	 * consumption is too high on overcast days, where production covers
	 * consumption without ever reaching it, and says nothing about whether the
	 * Ess is still discharging.
	 * </ul>
	 *
	 * @param consumption            the consumption forecast
	 * @param production             the production forecast
	 * @param now                    the current point in time
	 * @param windowEnd              end of the search window (exclusive)
	 * @param minimumDeficitDuration minimum duration of a deficit starting after
	 *                               {@code now}
	 * @param minimumSurplusDuration minimum duration of the surplus
	 * @return the horizon; or {@code null} if no qualifying deficit followed by a
	 *         long enough surplus was found before {@code windowEnd}
	 */
	private static Instant findHorizon(Prediction consumption, Prediction production, Instant now,
			Instant windowEnd, Duration minimumDeficitDuration, Duration minimumSurplusDuration) {
		var confirmedDeficit = false;
		Instant deficitStart = null;
		Instant surplusStart = null;
		var isFirstQuarter = true;
		for (var t : streamQuartersExclusive(now, windowEnd).toList()) {
			var consumptionValue = consumption.getAt(t);
			var productionValue = production.getAt(t);
			if (consumptionValue == null || productionValue == null) {
				continue;
			}
			var wasFirstQuarter = isFirstQuarter;
			isFirstQuarter = false;
			var end = t.plus(QUARTER);

			if (productionValue < consumptionValue) {
				surplusStart = null;
				if (!confirmedDeficit) {
					if (wasFirstQuarter) {
						confirmedDeficit = true;
					} else {
						if (deficitStart == null) {
							deficitStart = t;
						}
						confirmedDeficit = hasLasted(deficitStart, end, minimumDeficitDuration);
					}
				}
				continue;
			}

			// Surplus
			if (!confirmedDeficit) {
				deficitStart = null; // a deficit that was too short ended
				continue;
			}
			if (surplusStart == null) {
				surplusStart = t;
			}
			if (hasLasted(surplusStart, end, minimumSurplusDuration)) {
				return surplusStart;
			}
		}
		return null;
	}

	private static boolean hasLasted(Instant start, Instant end, Duration duration) {
		return Duration.between(start, end).compareTo(duration) >= 0;
	}

	private static boolean isEmpty(Prediction prediction) {
		return prediction == null || prediction.isEmpty();
	}

	/**
	 * Gets the next occurrence of {@code time} strictly after {@code now}.
	 *
	 * @param time the local time of day
	 * @param now  the current point in time
	 * @param zone the zone {@code time} is interpreted in
	 * @return the next occurrence
	 */
	private static Instant nextOccurrenceOf(LocalTime time, Instant now, ZoneId zone) {
		var nowZoned = ZonedDateTime.ofInstant(now, zone);
		var candidate = nowZoned.toLocalDate().atTime(time).atZone(zone);
		if (!candidate.isAfter(nowZoned)) {
			candidate = candidate.plusDays(1);
		}
		return candidate.toInstant();
	}
}
