package com.taxifriendlyaid.feature.profile.driver

import com.taxifriendlyaid.core.model.driver.DocumentStatus
import com.taxifriendlyaid.core.model.driver.DriverDocumentType
import com.taxifriendlyaid.core.model.driver.DriverOnboarding
import com.taxifriendlyaid.core.model.driver.OnboardingRequirement

/** One step of driver verification, as the checklist shows it. */
sealed interface ChecklistStep {
    data object NameAndPhone : ChecklistStep

    data object License : ChecklistStep

    data object Vehicle : ChecklistStep

    data class Document(val type: DriverDocumentType) : ChecklistStep
}

enum class StepState {
    TO_DO,
    DONE,

    /** Uploaded and waiting for staff. */
    IN_REVIEW,
    APPROVED,

    /** Staff turned it down; the review note says why. */
    REJECTED,
}

data class ChecklistItem(val step: ChecklistStep, val state: StepState, val note: String? = null)

/**
 * Turns the backend's list of missing requirements into the steps a driver
 * works through. The backend decides what is missing; this only arranges it.
 * Documents appear when they are required or already uploaded.
 */
internal fun DriverOnboarding.checklist(): List<ChecklistItem> {
    fun doneUnless(missing: Boolean) = if (missing) StepState.TO_DO else StepState.DONE

    val missingDocuments = missing.filterIsInstance<OnboardingRequirement.Document>().map { it.type }.toSet()
    val latest = latestDocuments
    val documentTypes = (missingDocuments + latest.keys).sortedBy { it.ordinal }

    return buildList {
        add(ChecklistItem(ChecklistStep.NameAndPhone, doneUnless(OnboardingRequirement.NameAndPhone in missing)))
        add(
            ChecklistItem(
                ChecklistStep.License,
                doneUnless(
                    OnboardingRequirement.LicenseDetails in missing ||
                        OnboardingRequirement.ValidLicenseExpiry in missing,
                ),
            ),
        )
        add(ChecklistItem(ChecklistStep.Vehicle, doneUnless(OnboardingRequirement.ActiveVehicle in missing)))
        documentTypes.forEach { type ->
            val document = latest[type]
            val state = when {
                document?.status == DocumentStatus.REJECTED -> StepState.REJECTED

                // Missing although a file exists: it has expired.
                type in missingDocuments -> StepState.TO_DO

                document?.status == DocumentStatus.APPROVED -> StepState.APPROVED

                else -> StepState.IN_REVIEW
            }
            add(
                ChecklistItem(
                    ChecklistStep.Document(type),
                    state,
                    note = document?.reviewNote?.takeIf {
                        state ==
                            StepState.REJECTED
                    },
                ),
            )
        }
    }
}

/** Requirements this app version cannot show as a step; listed so nothing is silently hidden. */
internal val DriverOnboarding.unknownRequirements: List<String>
    get() = missing.filterIsInstance<OnboardingRequirement.Unknown>().map { it.key }
