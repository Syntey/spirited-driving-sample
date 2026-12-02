package com.syntey.spiriteddriving.feature.map.ui.mapSheetScreen

import com.syntey.spiriteddriving.core.domain.error.OfflineException
import com.syntey.spiriteddriving.core.domain.geo.GeoPoint
import com.syntey.spiriteddriving.core.domain.geo.Length.Companion.kilometres
import com.syntey.spiriteddriving.core.domain.route.Budget
import com.syntey.spiriteddriving.core.domain.route.BudgetKind
import com.syntey.spiriteddriving.core.domain.route.FakeRoutePlanner
import com.syntey.spiriteddriving.core.domain.route.TripPlan
import com.syntey.spiriteddriving.core.domain.settings.CountryCode
import com.syntey.spiriteddriving.core.platform.binding.LocationAccess
import com.syntey.spiriteddriving.feature.map.model.ui.PlanningStatus
import com.syntey.spiriteddriving.feature.map.model.ui.RoutePlanningState
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

class MapSheetPlanCacheTest {

    private val main = MapSheetTestDispatcher()

    @BeforeTest
    fun setUp() = main.install()

    @AfterTest
    fun tearDown() = main.uninstall()

    @Test
    fun `switching back to a budget shows its plan without asking the planner again`() = runTest(main.dispatcher) {
        val plan = freshPlan()
        val trip = planFromPrague(plan)
        val first = trip.shownPlanning.budget

        trip.planning.actions.onBudgetClick(Budget.Time(60.minutes))
        advanceUntilIdle()
        trip.planning.actions.onBudgetClick(first)
        advanceUntilIdle()

        assertEquals(listOf(first, Budget.Time(60.minutes)), trip.routePlanner.requests.map { it.budget })
        assertEquals(plan, trip.shownPlanning.plan)
        assertEquals(plan.funRoutes.first().id, trip.shownPlanning.selectedRouteId)
        assertEquals(PlanningStatus.Planned, trip.shownPlanning.status)
    }

    @Test
    fun `switching between time and distance and back reuses the time plan`() = runTest(main.dispatcher) {
        val plan = freshPlan()
        val trip = planFromPrague(plan)
        val time = trip.shownPlanning.budget

        trip.planning.actions.onBudgetKindChange(BudgetKind.Distance)
        advanceUntilIdle()
        trip.planning.actions.onBudgetKindChange(BudgetKind.Time)
        advanceUntilIdle()

        assertEquals(listOf(time, Budget.Distance(30.kilometres)), trip.routePlanner.requests.map { it.budget })
        assertEquals(time, trip.shownPlanning.budget)
        assertEquals(plan, trip.shownPlanning.plan)
    }

    @Test
    fun `a no fun route plan shown again keeps its message and its budget button`() = runTest(main.dispatcher) {
        val noFunPlan = FakeRoutePlanner.Recorded.copy(
            expiresAt = Clock.System.now() + 4.hours,
            funRoutes = emptyList(),
            closestFunRouteBudget = Budget.Time(60.minutes),
        )
        val trip = planFromPrague(noFunPlan)
        val first = trip.planningState?.noFunRouteMessage
        val original = trip.shownPlanning.budget
        trip.routePlanner.plan = freshPlan()

        trip.planning.actions.onBudgetClick(Budget.Time(60.minutes))
        advanceUntilIdle()
        trip.planning.actions.onBudgetClick(original)
        advanceUntilIdle()

        assertEquals(2, trip.routePlanner.requests.size)
        assertNotNull(first?.useBudget)
        assertEquals(first, trip.planningState?.noFunRouteMessage)
    }

    @Test
    fun `Retry after a failed plan asks the planner again`() = runTest(main.dispatcher) {
        val trip = planFromPrague(freshPlan())
        trip.routePlanner.failure = OfflineException(cause = null)
        trip.planning.actions.onBudgetClick(Budget.Time(60.minutes))
        advanceUntilIdle()

        trip.routePlanner.failure = null
        trip.planning.actions.onRetryClick()
        advanceUntilIdle()

        assertEquals(3, trip.routePlanner.requests.size)
        assertEquals(PlanningStatus.Planned, trip.shownPlanning.status)
    }

    @Test
    fun `picking the budget of a failed plan again asks the planner again`() = runTest(main.dispatcher) {
        val trip = planFromPrague(freshPlan())
        val first = trip.shownPlanning.budget
        trip.routePlanner.failure = OfflineException(cause = null)
        trip.planning.actions.onBudgetClick(Budget.Time(60.minutes))
        advanceUntilIdle()
        trip.planning.actions.onBudgetClick(first)
        advanceUntilIdle()

        trip.routePlanner.failure = null
        trip.planning.actions.onBudgetClick(Budget.Time(60.minutes))
        advanceUntilIdle()

        assertEquals(3, trip.routePlanner.requests.size)
        assertEquals(Budget.Time(60.minutes), trip.routePlanner.requests.last().budget)
        assertEquals(PlanningStatus.Planned, trip.shownPlanning.status)
    }

    @Test
    fun `changing the vignettes plans again`() = runTest(main.dispatcher) {
        val trip = planFromPrague(freshPlan())

        trip.vignettes.setHasVignette(CountryCode.Czechia, hasVignette = true)
        advanceUntilIdle()

        assertEquals(2, trip.routePlanner.requests.size)
        assertNotEquals(trip.routePlanner.requests[0].vignettes, trip.routePlanner.requests[1].vignettes)
    }

    @Test
    fun `cancelling planning and picking the same destination again asks the planner again`() = runTest(main.dispatcher) {
        val trip = planFromPrague(freshPlan())

        trip.planning.actions.onCloseClick()
        advanceUntilIdle()
        trip.screen.actions.onSuggestionClick(firstCovered(trip))
        advanceUntilIdle()

        assertEquals(2, trip.routePlanner.requests.size)
        assertEquals(PlanningStatus.Planned, trip.shownPlanning.status)
    }

    @Test
    fun `a later location fix does not move a trip from my location off its first fix`() = runTest(main.dispatcher) {
        val trip = planFromPrague(freshPlan())
        val first = trip.shownPlanning.budget
        sendFix(trip, nearbyFix)

        trip.planning.actions.onBudgetClick(Budget.Time(60.minutes))
        advanceUntilIdle()
        trip.planning.actions.onBudgetClick(first)
        advanceUntilIdle()

        assertEquals(2, trip.routePlanner.requests.size)
        assertEquals(listOf(Points.prague, Points.prague), trip.routePlanner.requests.map { it.start.location })
    }

    @Test
    fun `My location after another start plans from the first fix and reuses its plan`() = runTest(main.dispatcher) {
        val trip = planFromPrague(freshPlan())
        sendFix(trip, nearbyFix)
        trip.planning.actions.onStartClick()
        trip.screen.actions.onSearchTextChange("karl")
        advanceUntilIdle()
        val other = trip.screen.viewState.value.suggestionRows.last { it.suggestion.isCovered }.suggestion
        trip.screen.actions.onSuggestionClick(other)
        advanceUntilIdle()

        trip.planning.actions.onStartClick()
        trip.screen.actions.onMyLocationClick()
        advanceUntilIdle()

        assertEquals(2, trip.routePlanner.requests.size)
        assertEquals(other.place.location, trip.routePlanner.requests.last().start.location)
        assertNull(trip.shownPlanning.start)
        assertEquals(PlanningStatus.Planned, trip.shownPlanning.status)
    }

    private val nearbyFix = GeoPoint(latitude = 50.0756, longitude = 14.4379)

    private val MapSheetFixture.shownPlanning: RoutePlanningState
        get() = checkNotNull(planningState?.planning)

    /** A plan that stays usable well past these tests. */
    private fun freshPlan(): TripPlan = FakeRoutePlanner.Recorded.copy(expiresAt = Clock.System.now() + 4.hours)

    /** A trip from the user's location at Prague to the first covered suggestion, planned with [plan]. */
    private fun TestScope.planFromPrague(plan: TripPlan): MapSheetFixture {
        val trip = mapSheetFixture(locationAccess = LocationAccess.Precise)
        trip.routePlanner.plan = plan
        advanceUntilIdle()
        sendFix(trip, Points.prague)
        trip.screen.actions.onSuggestionClick(searchForCovered(trip))
        advanceUntilIdle()
        return trip
    }
}
