package com.syntey.spiriteddriving.feature.map.domain

import com.syntey.spiriteddriving.core.domain.geo.GeoPoint
import com.syntey.spiriteddriving.core.domain.geo.Length.Companion.kilometres
import com.syntey.spiriteddriving.core.domain.place.Place
import com.syntey.spiriteddriving.core.domain.route.Budget
import com.syntey.spiriteddriving.core.domain.route.FakeRoutePlanner
import com.syntey.spiriteddriving.core.domain.route.TripPlan
import com.syntey.spiriteddriving.core.domain.route.TripRequest
import com.syntey.spiriteddriving.core.domain.settings.CountryCode
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class TripPlanCacheTest {

    private val plan = FakeRoutePlanner.Recorded
    private val expiresAt = plan.expiresAt
    private val earlyEnough = expiresAt - 2.hours

    @Test
    fun `a plan is reused just over thirty minutes before it expires`() = runTest {
        val cache = cacheWith(request(), plan)

        assertEquals(plan, cache.get(request(), at = expiresAt - 30.minutes - 1.seconds))
    }

    @Test
    fun `a plan is not reused exactly thirty minutes before it expires`() = runTest {
        val cache = cacheWith(request(), plan)

        assertNull(cache.get(request(), at = expiresAt - 30.minutes))
    }

    @Test
    fun `a plan is not reused less than thirty minutes before it expires`() = runTest {
        val cache = cacheWith(request(), plan)

        assertNull(cache.get(request(), at = expiresAt - 10.minutes))
    }

    @Test
    fun `a plan is not reused after it expires`() = runTest {
        val cache = cacheWith(request(), plan)

        assertNull(cache.get(request(), at = expiresAt + 1.seconds))
    }

    @Test
    fun `a request with another start is not reused`() = runTest {
        val cache = cacheWith(request(), plan)

        assertNull(cache.get(request(start = otherPlace), at = earlyEnough))
    }

    @Test
    fun `a request with another destination is not reused`() = runTest {
        val cache = cacheWith(request(), plan)

        assertNull(cache.get(request(destination = otherPlace), at = earlyEnough))
    }

    @Test
    fun `a request with another budget is not reused`() = runTest {
        val cache = cacheWith(request(), plan)

        assertNull(cache.get(request(budget = Budget.Time(45.minutes)), at = earlyEnough))
    }

    @Test
    fun `a request with another budget type is not reused`() = runTest {
        val cache = cacheWith(request(), plan)

        assertNull(cache.get(request(budget = Budget.Distance(30.kilometres)), at = earlyEnough))
    }

    @Test
    fun `a request with other vignettes is not reused`() = runTest {
        val cache = cacheWith(request(), plan)

        assertNull(cache.get(request(vignettes = setOf(CountryCode.Czechia)), at = earlyEnough))
    }

    @Test
    fun `a request with another hand-off waypoint limit is not reused`() = runTest {
        val cache = cacheWith(request(), plan)

        assertNull(cache.get(request(maxHandOffWaypoints = 4), at = earlyEnough))
    }

    @Test
    fun `a later plan for a request replaces the earlier one`() = runTest {
        val later = plan.copy(closestFunRouteBudget = Budget.Time(60.minutes))
        val cache = TripPlanCache()
        cache.put(request(), plan)

        cache.put(request(), later)

        assertEquals(later, cache.get(request(), at = earlyEnough))
    }

    private suspend fun cacheWith(request: TripRequest, plan: TripPlan) =
        TripPlanCache().apply { put(request, plan) }

    private fun request(
        start: Place = startPlace,
        destination: Place = destinationPlace,
        budget: Budget = Budget.Time(30.minutes),
        vignettes: Set<CountryCode> = emptySet(),
        maxHandOffWaypoints: Int = 9,
    ) = TripRequest(
        start = start,
        destination = destination,
        budget = budget,
        vignettes = vignettes,
        maxHandOffWaypoints = maxHandOffWaypoints,
    )

    private val startPlace = Place(name = "Vinohradská 12", area = "Prague 2", location = GeoPoint(latitude = 50.0755, longitude = 14.4378))
    private val destinationPlace =
        Place(name = "Karlštejn Castle", area = null, location = GeoPoint(latitude = 49.9394, longitude = 14.1882))
    private val otherPlace = Place(name = "Křivoklát Castle", area = null, location = GeoPoint(latitude = 50.0, longitude = 13.9))
}
