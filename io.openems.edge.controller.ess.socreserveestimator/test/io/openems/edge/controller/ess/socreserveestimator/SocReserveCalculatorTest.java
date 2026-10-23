package io.openems.edge.controller.ess.socreserveestimator;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Arrays;

import org.junit.Test;

import io.openems.edge.controller.ess.socreserveestimator.SocReserveCalculator.Result;
import io.openems.edge.predictor.api.prediction.Prediction;

public class SocReserveCalculatorTest {

	private static final Instant NOW = Instant.parse("2026-01-15T22:00:00Z");
	private static final Duration MINIMUM_DEFICIT_DURATION = Duration.ofMinutes(60);
	private static final Duration MINIMUM_SURPLUS_DURATION = Duration.ofMinutes(30);
	private static final LocalTime FALLBACK_TIME = LocalTime.of(8, 0);
	private static final ZoneId ZONE = ZoneId.of("UTC");
	private static final int QUARTERS_PER_DAY = 96;

	private static Integer[] repeat(int value, int count) {
		var result = new Integer[count];
		Arrays.fill(result, value);
		return result;
	}

	/**
	 * Builds {@code deficitQuarters} zeros followed by {@code surplusQuarters}
	 * quarters of {@code surplusValue}.
	 */
	private static Integer[] zerosThen(int deficitQuarters, int surplusValue, int surplusQuarters) {
		var result = repeat(surplusValue, deficitQuarters + surplusQuarters);
		Arrays.fill(result, 0, deficitQuarters, 0);
		return result;
	}

	private static Result calculate(Prediction consumption, Prediction production, Instant now, double safetyMargin,
			int endSocReservePercent, int capacityWh, int clampLowPercent, int clampHighPercent) {
		return SocReserveCalculator.calculate(consumption, production, now, MINIMUM_DEFICIT_DURATION,
				MINIMUM_SURPLUS_DURATION, FALLBACK_TIME, ZONE, safetyMargin, endSocReservePercent, capacityWh,
				clampLowPercent, clampHighPercent);
	}

	private static Result calculate(Prediction consumption, Prediction production, int capacityWh) {
		return calculate(consumption, production, NOW, 0.0, 0, capacityWh, 0, 100);
	}

	private static void assertNoDataProblems(Result result) {
		assertFalse(result.essCapacityMissing());
		assertFalse(result.consumptionPredictionMissing());
		assertFalse(result.productionPredictionMissing());
		assertFalse(result.predictionValuesMissing());
	}

	@Test
	public void normalNight_realisticScenario() {
		// No production for 8h (32 quarters), then production above consumption;
		// constant 400W consumption.
		var production = Prediction.from(NOW, zerosThen(32, 1200, 2));
		var consumption = Prediction.from(NOW, repeat(400, 34));

		var result = calculate(consumption, production, NOW, 0.1, 10, 10_000, 5, 80);

		assertEquals(NOW.plusSeconds(8 * 3600), result.horizon());
		assertEquals(4520, result.requiredReserveEnergyWh()); // (400*0.25*32)*1.1 + 10%*10000
		assertEquals(45, result.calculatedMinSocPercent());
		assertNoDataProblems(result);
		assertFalse(result.noRechargeExpected());
		assertFalse(result.clamped());
	}

	@Test
	public void alreadyInDeficitAtNow_findsImminentHorizonNotAFullDayAway() {
		// Evaluated shortly before sunrise: a deficit already in progress right now
		// is accepted immediately, without the minimum deficit duration.
		var production = Prediction.from(NOW, zerosThen(3, 1200, 2));
		var consumption = Prediction.from(NOW, repeat(600, 5));

		var result = calculate(consumption, production, 10_000);

		assertEquals(NOW.plusSeconds(45 * 60), result.horizon());
		assertEquals(450, result.requiredReserveEnergyWh()); // 3 * 600W * 0.25h
		assertNoDataProblems(result);
	}

	@Test
	public void sunnyAfternoon_horizonIsAfterTheComingNight() {
		// Evaluated while production still covers consumption: the horizon must not
		// collapse to "now", it is the surplus after the coming night.
		var productionValues = repeat(2000, 14);
		Arrays.fill(productionValues, 4, 12, 0); // night: 8 quarters
		var production = Prediction.from(NOW, productionValues);
		var consumption = Prediction.from(NOW, repeat(400, 14));

		var result = calculate(consumption, production, 10_000);

		assertEquals(NOW.plusSeconds(12 * 15 * 60), result.horizon());
		assertEquals(800, result.requiredReserveEnergyWh()); // 8 * 400W * 0.25h
		assertFalse(result.noRechargeExpected());
	}

	@Test
	public void daytimeDip_isIgnoredForHorizonButStillCountsInBalance() {
		// A passing thunderstorm briefly drops production below consumption while
		// production covers consumption right now. The dip is shorter than the
		// minimum deficit duration and must not be mistaken for nightfall, but its
		// energy deficit still counts into the balance.
		var productionValues = repeat(1200, 34);
		productionValues[10] = 200; // thunderstorm: 2 quarters = 30min
		productionValues[11] = 200;
		Arrays.fill(productionValues, 24, 32, 0); // real night: 8 quarters = 2h
		var production = Prediction.from(NOW, productionValues);
		var consumption = Prediction.from(NOW, repeat(400, 34));

		var result = calculate(consumption, production, 10_000);

		assertEquals(NOW.plusSeconds(8 * 3600), result.horizon());
		// Storm: 2 * (400-200)W * 0.25h = 100 Wh. Night: 8 * 400W * 0.25h = 800 Wh.
		assertEquals(900, result.requiredReserveEnergyWh());
		assertEquals(9, result.calculatedMinSocPercent());
	}

	@Test
	public void briefSurplus_isNotTheHorizon() {
		// A single quarter of surplus (shorter than the minimum surplus duration) is
		// not enough to stop discharging.
		var production = Prediction.from(NOW, new Integer[] { 0, 0, 500, 0, 0, 500, 500 });
		var consumption = Prediction.from(NOW, repeat(400, 7));

		var result = calculate(consumption, production, 10_000);

		assertEquals(NOW.plusSeconds(5 * 15 * 60), result.horizon());
		assertEquals(400, result.requiredReserveEnergyWh()); // 4 deficit quarters * 100 Wh
	}

	@Test
	public void overcastMorning_lowProductionCoveringConsumptionIsTheHorizon() {
		// Production never reaches 1 kW, but covers consumption from quarter 8 on:
		// the Ess stops discharging there.
		var production = Prediction.from(NOW, zerosThen(8, 500, 4));
		var consumption = Prediction.from(NOW, repeat(330, 12));

		var result = calculate(consumption, production, 10_000);

		assertEquals(NOW.plusSeconds(2 * 3600), result.horizon());
		assertFalse(result.noRechargeExpected());
	}

	@Test
	public void overcastDay_noSurplus_reserveCoversWholeWindow() {
		// Production stays below consumption for the whole forecast: no recharge is
		// expected, the reserve covers the full 24h. This is a valid result, not a
		// data problem.
		var production = Prediction.from(NOW, repeat(500, QUARTERS_PER_DAY));
		var consumption = Prediction.from(NOW, repeat(600, QUARTERS_PER_DAY));

		var result = calculate(consumption, production, 10_000);

		assertEquals(NOW.plusSeconds(24 * 3600), result.horizon());
		assertEquals(2400, result.requiredReserveEnergyWh()); // 96 * 100W * 0.25h
		assertTrue(result.noRechargeExpected());
		assertNoDataProblems(result);
	}

	@Test
	public void worseOutlook_neverLowersReserve() {
		// Same night, once with a sunny and once with an overcast next morning. A
		// worse outlook must never result in a lower reserve.
		var consumption = Prediction.from(NOW, repeat(400, QUARTERS_PER_DAY));
		var sunny = Prediction.from(NOW, zerosThen(40, 2000, QUARTERS_PER_DAY - 40));
		var overcast = Prediction.from(NOW, zerosThen(40, 300, QUARTERS_PER_DAY - 40));

		var sunnyResult = calculate(consumption, sunny, 10_000);
		var overcastResult = calculate(consumption, overcast, 10_000);

		assertFalse(sunnyResult.noRechargeExpected());
		assertTrue(overcastResult.noRechargeExpected());
		assertTrue(overcastResult.requiredReserveEnergyWh() > sunnyResult.requiredReserveEnergyWh());
	}

	@Test
	public void surplusThroughout_noReserveNeededAndNoRechargeInfo() {
		var production = Prediction.from(NOW, repeat(300, QUARTERS_PER_DAY));
		var consumption = Prediction.from(NOW, repeat(200, QUARTERS_PER_DAY));

		var result = calculate(consumption, production, NOW, 0.0, 10, 8_000, 5, 80);

		assertEquals(800, result.requiredReserveEnergyWh()); // 10% of 8'000 Wh, nothing else
		assertEquals(10, result.calculatedMinSocPercent());
		assertFalse(result.noRechargeExpected());
		assertFalse(result.clamped());
	}

	@Test
	public void missingConsumptionQuarter_isSkippedAndCounted() {
		var production = Prediction.from(NOW, zerosThen(4, 1200, 2));
		var consumption = Prediction.from(NOW, new Integer[] { 300, 300, null, 300, 300, 300 });

		var result = calculate(consumption, production, 1_000);

		assertEquals(NOW.plusSeconds(60 * 60), result.horizon());
		assertEquals(225, result.requiredReserveEnergyWh()); // 3 * 300W * 0.25h
		assertEquals(1, result.missingConsumptionQuarters());
		assertEquals(0, result.missingProductionQuarters());
		assertTrue(result.predictionValuesMissing());
		assertFalse(result.productionPredictionMissing());
	}

	@Test
	public void missingProductionQuarter_countsAsZeroProduction() {
		var production = Prediction.from(NOW, new Integer[] { 200, 200, null, 200, 1200, 1200 });
		var consumption = Prediction.from(NOW, repeat(300, 6));

		var result = calculate(consumption, production, 1_000);

		assertEquals(NOW.plusSeconds(60 * 60), result.horizon());
		// 3 * 100W * 0.25h + 1 * 300W * 0.25h = 150 Wh
		assertEquals(150, result.requiredReserveEnergyWh());
		assertEquals(0, result.missingConsumptionQuarters());
		assertEquals(1, result.missingProductionQuarters());
		assertTrue(result.predictionValuesMissing());
	}

	@Test
	public void emptyProductionPrediction_assumesNoProductionUntilFallbackTime() {
		var consumption = Prediction.from(NOW, repeat(400, QUARTERS_PER_DAY));

		var result = calculate(consumption, Prediction.EMPTY_PREDICTION, NOW, 0.1, 10, 10_000, 5, 80);

		// NOW is 22:00 UTC, 08:00 has already passed today -> tomorrow.
		assertEquals(Instant.parse("2026-01-16T08:00:00Z"), result.horizon());
		// 40 quarters * 400W * 0.25h = 4000 Wh, * 1.1 + 1000 Wh
		assertEquals(5400, result.requiredReserveEnergyWh());
		assertEquals(54, result.calculatedMinSocPercent());
		assertTrue(result.productionPredictionMissing());
		assertFalse(result.predictionValuesMissing());
		assertFalse(result.noRechargeExpected());
	}

	@Test
	public void fallbackHorizon_staysOnSameDayIfStillAhead() {
		var earlyNow = Instant.parse("2026-01-15T05:00:00Z");
		var consumption = Prediction.from(earlyNow, repeat(400, QUARTERS_PER_DAY));

		var result = calculate(consumption, Prediction.EMPTY_PREDICTION, earlyNow, 0.0, 0, 10_000, 0, 100);

		assertEquals(Instant.parse("2026-01-15T08:00:00Z"), result.horizon());
	}

	@Test
	public void emptyConsumptionPrediction_protectsEverything() {
		var production = Prediction.from(NOW, zerosThen(4, 1200, 2));

		var result = calculate(Prediction.EMPTY_PREDICTION, production, NOW, 0.1, 10, 10_000, 5, 80);

		assertEquals(80, result.calculatedMinSocPercent());
		assertTrue(result.consumptionPredictionMissing());
		assertFalse(result.essCapacityMissing());
		assertFalse(result.clamped());
	}

	@Test
	public void zeroCapacity_protectsEverything() {
		var production = Prediction.from(NOW, zerosThen(4, 1200, 2));
		var consumption = Prediction.from(NOW, repeat(400, 6));

		var result = calculate(consumption, production, NOW, 0.1, 10, 0, 5, 80);

		assertEquals(0, result.requiredReserveEnergyWh());
		assertEquals(80, result.calculatedMinSocPercent());
		assertEquals(NOW, result.horizon());
		assertTrue(result.essCapacityMissing());
		assertFalse(result.consumptionPredictionMissing());
		assertFalse(result.clamped());
	}

	@Test
	public void safetyMargin_isAppliedOnTopOfRequiredEnergy() {
		var production = Prediction.from(NOW, zerosThen(1, 1200, 2));
		var consumption = Prediction.from(NOW, repeat(400, 3));

		var result = calculate(consumption, production, NOW, 0.5, 0, 1_000, 5, 80);

		// 400W * 0.25h = 100 Wh, * 1.5 safety margin = 150 Wh
		assertEquals(150, result.requiredReserveEnergyWh());
		assertEquals(15, result.calculatedMinSocPercent());
	}

	@Test
	public void resultBelowClampLow_isLiftedUp() {
		var production = Prediction.from(NOW, zerosThen(1, 1200, 2));
		var consumption = Prediction.from(NOW, repeat(300, 3));

		var result = calculate(consumption, production, NOW, 0.0, 0, 10_000, 5, 80);

		assertEquals(5, result.calculatedMinSocPercent());
		assertTrue(result.clamped());
	}

	@Test
	public void resultAboveClampHigh_isPulledDown() {
		var production = Prediction.from(NOW, zerosThen(4, 6000, 2));
		var consumption = Prediction.from(NOW, repeat(5000, 6));

		var result = calculate(consumption, production, NOW, 0.0, 0, 1_000, 5, 80);

		assertEquals(5_000, result.requiredReserveEnergyWh()); // 4 * 5000W * 0.25h
		assertEquals(80, result.calculatedMinSocPercent());
		assertTrue(result.clamped());
	}
}
