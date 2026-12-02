package com.syntey.spiriteddriving.feature.map.domain

import app.futured.arkitekt.crusecases.UseCase
import com.syntey.spiriteddriving.core.domain.route.Budget
import com.syntey.spiriteddriving.core.domain.route.RoutePlanner
import com.syntey.spiriteddriving.core.domain.route.TripPlan
import com.syntey.spiriteddriving.core.domain.route.TripRequest
import com.syntey.spiriteddriving.core.domain.place.Place
import com.syntey.spiriteddriving.core.domain.settings.VignetteSettings
import kotlinx.coroutines.flow.first
import kotlin.time.Instant
import org.koin.core.annotation.Factory
import com.syntey.spiriteddriving.feature.map.tools.Constants

/**
 * Plans the routes from [Args.start] to [Args.destination] within [Args.budget]. A plan the trip already got is returned from
 * [tripPlanCache] instead, until it's about to expire. Only successful plans are cached, so a failure is asked again. Throws
 * `OfflineException` without a connection.
 */
@Factory
internal class PlanTripUseCase(
    private val routePlanner: RoutePlanner,
    private val vignetteSettings: VignetteSettings,
    private val tripPlanCache: TripPlanCache,
) : UseCase<PlanTripUseCase.Args, TripPlan> {

    /** [at] is the time of the request, against which a remembered plan's expiry is checked. */
    data class Args(val start: Place, val destination: Place, val budget: Budget, val at: Instant)

    override suspend fun build(args: Args): TripPlan {
        val request = TripRequest(
            start = args.start,
            destination = args.destination,
            budget = args.budget,
            vignettes = vignetteSettings.observeVignettes().first(),
            maxHandOffWaypoints = Constants.Trip.HAND_OFF_WAYPOINTS,
        )
        tripPlanCache.get(request, args.at)?.let { return it }
        return routePlanner.plan(request).also { tripPlanCache.put(request, it) }
    }
}
