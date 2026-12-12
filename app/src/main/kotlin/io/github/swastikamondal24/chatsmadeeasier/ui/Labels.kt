package io.github.swastikamondal24.chatsmadeeasier.ui

import androidx.annotation.StringRes
import io.github.swastikamondal24.chatsmadeeasier.R
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.EngineFlag
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ImportError
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.UnsupportedImport
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ValueKind
import io.github.swastikamondal24.chatsmadeeasier.core.privacyverify.FindingCategory
import io.github.swastikamondal24.chatsmadeeasier.core.privacyverify.FindingReason
import io.github.swastikamondal24.chatsmadeeasier.importing.ProblemKind
import io.github.swastikamondal24.chatsmadeeasier.importing.SaveFailure
import io.github.swastikamondal24.chatsmadeeasier.importing.ShareRefusal
import io.github.swastikamondal24.chatsmadeeasier.importing.ShelfProblem

/*
 * Every code the core modules return, turned into plain words. `when` over an
 * enum must cover every value, so a new code cannot ship without a sentence.
 */
object Labels {
    @StringRes
    fun category(c: FindingCategory): Int = when (c) {
        FindingCategory.PHONE -> R.string.cat_phone
        FindingCategory.CARD -> R.string.cat_card
        FindingCategory.GOVERNMENT_ID -> R.string.cat_government_id
        FindingCategory.BANK -> R.string.cat_bank
        FindingCategory.CREDENTIAL -> R.string.cat_credential
        FindingCategory.EMAIL -> R.string.cat_email
        FindingCategory.PAYMENT -> R.string.cat_payment
        FindingCategory.URL -> R.string.cat_url
        FindingCategory.LOCATION -> R.string.cat_location
        FindingCategory.NAME -> R.string.cat_name
        FindingCategory.ADDRESS -> R.string.cat_address
        FindingCategory.NUMBER -> R.string.cat_number
        FindingCategory.PLACEHOLDER -> R.string.cat_placeholder
        FindingCategory.UNSCANNABLE -> R.string.cat_unscannable
    }

    @StringRes
    fun reason(r: FindingReason): Int = when (r) {
        FindingReason.KNOWN_VALUE, FindingReason.KNOWN_NAME_FULL -> R.string.why_known_value

        FindingReason.KNOWN_NAME_PART, FindingReason.HONORIFIC_NAME -> R.string.why_name

        FindingReason.PHONE_SHAPE, FindingReason.WHATSAPP_PHONE_LINK -> R.string.why_phone

        FindingReason.NUMBER_WORDS, FindingReason.HOMOGLYPH_DIGITS -> R.string.why_number_words

        FindingReason.SPLIT_ACROSS_MESSAGES -> R.string.why_split

        FindingReason.LONG_DIGIT_RUN,
        FindingReason.DIGITS_IN_CONTEXT,
        FindingReason.CONTEXT_VALUE -> R.string.why_digits

        FindingReason.CARD_SHAPE, FindingReason.AADHAAR_SHAPE -> R.string.why_card

        FindingReason.EMAIL_SHAPE, FindingReason.OBFUSCATED_EMAIL -> R.string.why_email

        FindingReason.PAYMENT_HANDLE_SHAPE, FindingReason.PAYMENT_LINK -> R.string.why_payment

        FindingReason.PAN_SHAPE, FindingReason.IFSC_SHAPE, FindingReason.VEHICLE_SHAPE, FindingReason.LETTER_DIGIT_ID,
        FindingReason.SOCIAL_HANDLE -> R.string.why_id

        FindingReason.HIGH_ENTROPY_TOKEN, FindingReason.KNOWN_KEY_PREFIX -> R.string.why_secret

        FindingReason.URL_CREDENTIALS, FindingReason.URL_SENSITIVE_PARAMETER, FindingReason.INVITE_LINK,
        FindingReason.CAPABILITY_LINK, FindingReason.LOCATION_LINK, FindingReason.SHORTENED_LINK,
        FindingReason.UNMASKED_URL -> R.string.why_link

        FindingReason.UNTRUSTED_PLACEHOLDER, FindingReason.ALIAS_METADATA_MISMATCH -> R.string.why_placeholder

        FindingReason.INPUT_TOO_LONG, FindingReason.TOO_MANY_FINDINGS -> R.string.why_too_long
    }

    @StringRes
    fun flag(f: EngineFlag): Int = when (f) {
        EngineFlag.AMBIGUOUS_NAME -> R.string.flag_ambiguous_name
        EngineFlag.PLACEHOLDER_COLLISION -> R.string.flag_placeholder
        EngineFlag.NEW_PARTICIPANT -> R.string.flag_new_participant
    }

    @StringRes
    fun kind(k: ValueKind): Int = when (k) {
        ValueKind.NAME -> R.string.kind_name
        ValueKind.PHONE -> R.string.kind_phone
        ValueKind.EMAIL -> R.string.kind_email
        ValueKind.LINK -> R.string.kind_link
        ValueKind.PAYMENT_ID -> R.string.kind_payment_id
        ValueKind.ADDRESS -> R.string.kind_address
        ValueKind.LOCATION -> R.string.kind_location
        ValueKind.DATE -> R.string.kind_date
        ValueKind.CARD -> R.string.kind_card
        ValueKind.BANK -> R.string.kind_bank
        ValueKind.GOVERNMENT_ID -> R.string.kind_government_id
        ValueKind.CREDENTIAL -> R.string.kind_credential
        ValueKind.HANDLE -> R.string.kind_handle
        ValueKind.VEHICLE -> R.string.kind_vehicle
        ValueKind.AMOUNT -> R.string.kind_amount
        ValueKind.NUMBER -> R.string.kind_number
    }

    @StringRes
    fun shelfProblem(p: ShelfProblem): Int = when (p) {
        ShelfProblem.KEY_LOST -> R.string.shelf_key_lost
        ShelfProblem.INSECURE_DEVICE -> R.string.shelf_insecure
        ShelfProblem.NEWER_VERSION -> R.string.shelf_newer
        ShelfProblem.DAMAGED -> R.string.shelf_damaged
        ShelfProblem.RESET_INCOMPLETE -> R.string.shelf_reset
        ShelfProblem.TEMPORARY -> R.string.shelf_temporary
    }

    @StringRes
    fun saveFailure(f: SaveFailure): Int = when (f) {
        SaveFailure.NOT_FOUND -> R.string.save_failed_gone
        SaveFailure.CHANGED -> R.string.save_failed_changed
        SaveFailure.FULL -> R.string.save_failed_full
        SaveFailure.FAILED -> R.string.save_failed_other
    }

    /** Title and body of the problem screen. */
    fun problem(p: ProblemKind): Pair<Int, Int> = when (p) {
        is ProblemKind.Unsupported -> R.string.problem_title_unsupported to unsupported(p.reason)

        is ProblemKind.Failed -> R.string.problem_title_failed to failed(p.error)

        is ProblemKind.Share -> R.string.problem_title_share to when (p.refusal) {
            ShareRefusal.MULTIPLE_FILES -> R.string.problem_share_multiple
            ShareRefusal.NO_FILE -> R.string.problem_share_no_file
            ShareRefusal.UNSUPPORTED_LOCATION -> R.string.problem_share_location
        }

        ProblemKind.Expired -> R.string.problem_title_expired to R.string.problem_expired

        ProblemKind.Restarted -> R.string.problem_title_restarted to R.string.problem_restarted
    }

    @StringRes
    private fun unsupported(u: UnsupportedImport): Int = when (u) {
        UnsupportedImport.EMPTY_FILE -> R.string.problem_empty
        UnsupportedImport.NOT_A_WHATSAPP_EXPORT -> R.string.problem_not_export
        UnsupportedImport.INSUFFICIENT_STRUCTURE -> R.string.problem_structure
        UnsupportedImport.YEAR_FIRST_DATES -> R.string.problem_year_first
        UnsupportedImport.CONFLICTING_DATE_ORDER -> R.string.problem_conflicting_dates
        UnsupportedImport.NOT_TEXT -> R.string.problem_not_text
        UnsupportedImport.UNSUPPORTED_ENCODING -> R.string.problem_encoding
        UnsupportedImport.MALFORMED_TEXT -> R.string.problem_malformed
        UnsupportedImport.TOO_LARGE -> R.string.problem_too_large
        UnsupportedImport.ARCHIVE_LIMIT_EXCEEDED -> R.string.problem_archive_limit
        UnsupportedImport.SUSPICIOUS_ARCHIVE -> R.string.problem_suspicious_archive
        UnsupportedImport.UNREADABLE_ARCHIVE -> R.string.problem_unreadable_archive
        UnsupportedImport.NO_TRANSCRIPT_IN_ARCHIVE -> R.string.problem_no_transcript
        UnsupportedImport.TRANSCRIPT_NOT_FOUND -> R.string.problem_transcript_gone
    }

    @StringRes
    private fun failed(e: ImportError): Int = when (e) {
        ImportError.IO_ERROR -> R.string.problem_io
        ImportError.SOURCE_CHANGED -> R.string.problem_changed
        ImportError.MASKING_FAILED -> R.string.problem_masking
        ImportError.INTERNAL -> R.string.problem_internal
    }
}
