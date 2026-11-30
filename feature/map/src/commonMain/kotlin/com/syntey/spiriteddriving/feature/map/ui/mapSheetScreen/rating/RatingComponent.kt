package com.syntey.spiriteddriving.feature.map.ui.mapSheetScreen.rating

import app.futured.arkitekt.annotation.GenerateFactory
import app.futured.arkitekt.crusecases.execute
import co.touchlab.kermit.Logger
import com.arkivanov.essenty.backhandler.BackCallback
import com.syntey.spiriteddriving.core.domain.drive.DriveQuestion
import com.syntey.spiriteddriving.core.domain.drive.Rating
import com.syntey.spiriteddriving.core.domain.drive.RatingReason
import com.syntey.spiriteddriving.core.domain.drive.Thumb
import com.syntey.spiriteddriving.core.domain.error.OfflineException
import com.syntey.spiriteddriving.core.domain.work.AppWork
import com.syntey.spiriteddriving.core.resources.datetime.driveTimeText
import com.syntey.spiriteddriving.core.ui.base.AppComponent
import com.syntey.spiriteddriving.core.ui.base.AppComponentContext
import com.syntey.spiriteddriving.feature.map.domain.MarkNotDrivenUseCase
import com.syntey.spiriteddriving.feature.map.domain.ObserveDistanceUnitUseCase
import com.syntey.spiriteddriving.feature.map.domain.RateDriveUseCase
import com.syntey.spiriteddriving.feature.map.domain.ShouldOfferReminderUseCase
import com.syntey.spiriteddriving.feature.map.domain.SkipDriveQuestionUseCase
import com.syntey.spiriteddriving.feature.map.domain.TurnOnRemindersUseCase
import com.syntey.spiriteddriving.feature.map.model.ui.RatingStep
import com.syntey.spiriteddriving.feature.map.model.ui.SheetHeight
import com.syntey.spiriteddriving.feature.map.ui.mapSheetScreen.MapSheetHost
import kotlin.time.Clock
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.datetime.TimeZone
import org.koin.core.annotation.Factory
import org.koin.core.annotation.InjectedParam

/**
 * The rating of a drive: the thumbs, the reasons, the reminder offer, Send and Not driven. Nothing is sent until Send, so a
 * step closed without it drops the rating. A step of the sheet's stack, which replaces everything above the root search;
 * closing it pops it.
 */
@Factory
@GenerateFactory
internal class RatingComponent(
    @InjectedParam componentContext: AppComponentContext,
    @InjectedParam private val host: MapSheetHost,
    @InjectedParam private val args: Args,
    private val appWork: AppWork,
    private val rateDriveUseCase: RateDriveUseCase,
    private val skipDriveQuestionUseCase: SkipDriveQuestionUseCase,
    private val markNotDrivenUseCase: MarkNotDrivenUseCase,
    private val shouldOfferReminderUseCase: ShouldOfferReminderUseCase,
    private val turnOnRemindersUseCase: TurnOnRemindersUseCase,
    private val observeDistanceUnitUseCase: ObserveDistanceUnitUseCase,
) : AppComponent<RatingViewState, Nothing>(
    componentContext = componentContext,
    defaultState = RatingViewState(
        step = RatingStep(
            question = args.question,
            driveTime = driveTimeText(args.question.startedAt, Clock.System.now(), TimeZone.currentSystemDefault()),
        ),
    ),
),
    RatingScreen,
    RatingScreen.Actions {

    /** @property question The drive's question, which the rating answers. */
    data class Args(val question: DriveQuestion)

    private val logger = Logger.withTag("RatingComponent")

    override val viewState: StateFlow<RatingViewState> = componentState

    override val actions: RatingScreen.Actions = this

    // Back closes the step as its close button does; the step's own handler wins over the parent's while it's on top
    private val backCallback = BackCallback { close() }

    init {
        backHandler.register(backCallback)
        observeDistanceUnit()
    }

    // Observed, so a unit picked in Settings applies while the drive is rated
    private fun observeDistanceUnit() = observeDistanceUnitUseCase.execute {
        onNext { unit -> componentState.update { it.copy(distanceUnit = unit) } }
        onError { error -> logger.e(error) { "Distance unit not observed" } }
    }

    // Tapping the thumb already picked changes nothing
    override fun onThumbClick(thumb: Thumb) {
        val step = componentState.value.step
        if (step.rating?.thumb == thumb) return
        updateRating(Rating(thumb))
        // The reasons come below the thumbs, so a collapsed sheet opens to show them
        if (host.sheetHeight == SheetHeight.Collapsed) host.requestSheetHeight(SheetHeight.Half)
        if (step.rating == null) offerReminder()
    }

    // Only the reasons of the picked thumb can be picked
    override fun onReasonClick(reason: RatingReason) {
        val rating = componentState.value.step.rating ?: return
        if (reason.thumb != rating.thumb) return
        val reasons = if (reason in rating.reasons) rating.reasons - reason else rating.reasons + reason
        updateRating(Rating(rating.thumb, reasons))
    }

    // Marked not driven, the question is already cleared, so the step closes without a skip
    override fun onNotDrivenClick() {
        val driveId = componentState.value.step.question.driveId
        // In AppWork, as the step pops right after and the removal has to be sent through that
        appWork.launch {
            runCatching { markNotDrivenUseCase.build(driveId) }.onFailure { error ->
                // Offline, the removal is sent later, so it isn't logged
                if (error !is OfflineException) logger.e(error) { "Drive not marked as not driven" }
            }
        }
        host.onStepClosed()
    }

    // Hidden at once, so the offer doesn't wait for the settings to open
    override fun onReminderOfferClick() {
        updateStep { it.copy(showsReminderOffer = false) }
        // In AppWork, as the step may pop before the settings are opened
        appWork.launch {
            runCatching { turnOnRemindersUseCase.build(Unit) }.onFailure { error ->
                logger.e(error) { "Reminders not turned on" }
            }
        }
    }

    // Send is shown once a thumb is picked, so the rating is there; the step pops after it is sent
    override fun onSendClick() {
        val step = componentState.value.step
        val rating = step.rating ?: return
        sendRating(step.question.driveId, rating)
        host.onStepClosed()
    }

    override fun onCloseClick() = close()

    // A step closed without Send drops its rating and the drive's question, so it isn't asked about again
    fun close() {
        skipDriveQuestion(componentState.value.step.question.driveId)
        host.onStepClosed()
    }

    // Asked after the first thumb only: the offer is for the user who has just rated a drive
    private fun offerReminder() = shouldOfferReminderUseCase.execute {
        onSuccess { shouldOffer -> if (shouldOffer) showReminderOffer() }
        onError { error -> logger.e(error) { "Reminder offer not read" } }
    }

    private fun showReminderOffer() = updateStep { it.copy(showsReminderOffer = true) }

    private fun updateRating(rating: Rating) = updateStep { it.copy(rating = rating) }

    // In AppWork, so the send isn't cancelled when the step pops right after it
    private fun sendRating(driveId: String, rating: Rating) = appWork.launch {
        runCatching { rateDriveUseCase.build(RateDriveUseCase.Args(driveId = driveId, rating = rating)) }.onFailure { error ->
            // Offline, the rating is sent later, so it isn't logged
            if (error !is OfflineException) logger.e(error) { "Rating not sent" }
        }
    }

    // In AppWork, as the step pops right after and the question has to be dropped through that
    private fun skipDriveQuestion(driveId: String) = appWork.launch {
        runCatching { skipDriveQuestionUseCase.build(driveId) }.onFailure { error ->
            logger.e(error) { "Drive question not skipped" }
        }
    }

    private fun updateStep(change: (RatingStep) -> RatingStep) {
        componentState.update { state -> state.copy(step = change(state.step)) }
    }
}
