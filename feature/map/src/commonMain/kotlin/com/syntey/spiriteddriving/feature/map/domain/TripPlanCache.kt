package com.syntey.spiriteddriving.feature.map.domain

import com.syntey.spiriteddriving.core.domain.route.TripPlan
import com.syntey.spiriteddriving.core.domain.route.TripRequest
import com.syntey.spiriteddriving.feature.map.tools.Constants
import org.koin.core.annotation.Factory
import kotlin.time.Instant

/**
 * The plans one route planning has got, by request, so that switching back to a budget shows its plan without asking
 * the backend again. One per route planning: it is injected into [PlanTripUseCase], which `RoutePlanningComponent`
 * injects, so it ends when planning closes. Making it a single instance would keep plans across trips.
 */
@Factory
internal class TripPlanCache {

    private val plans = mutableMapOf<TripRequest, TripPlan>()

    /** The plan stored for [request], unless it is within [Constants.Trip.PLAN_REUSE_MARGIN] of expiring at [at]. */
    fun get(request: TripRequest, at: Instant): TripPlan? {
        val plan = plans[request] ?: return null
        val reusable = plan.expiresAt - at > Constants.Trip.PLAN_REUSE_MARGIN
        if (!reusable) plans.remove(request)
        return plan.takeIf { reusable }
    }

    fun put(request: TripRequest, plan: TripPlan) {
        plans[request] = plan
    }
}
