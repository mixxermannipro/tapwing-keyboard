// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.debug

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.app.assist.AssistStructure
import android.content.Intent
import android.os.Build
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.service.autofill.AutofillService
import android.service.autofill.Dataset
import android.service.autofill.FillCallback
import android.service.autofill.FillRequest
import android.service.autofill.FillResponse
import android.service.autofill.InlinePresentation
import android.service.autofill.SaveCallback
import android.service.autofill.SaveRequest
import android.view.autofill.AutofillId
import android.view.autofill.AutofillValue
import android.widget.RemoteViews
import androidx.annotation.RequiresApi
import androidx.autofill.inline.v1.InlineSuggestionUi
import java.util.concurrent.atomic.AtomicInteger

/**
 * Debug-only deterministic AutofillService for automated Issue #212 tests.
 * Never replaces real Bitwarden verification (documented separately as NICHT VERIFIZIERT
 * when no isolated authorized Bitwarden test profile is available).
 */
class DebugTestAutofillService : AutofillService() {

    enum class Mode {
        MULTI_INLINE,
        EMPTY,
        AUTH_LOCKED,
        DELAYED_STALE,
        NON_INLINE_DROPDOWN
    }

    override fun onFillRequest(
        request: FillRequest,
        cancellationSignal: CancellationSignal,
        callback: FillCallback
    ) {
        val currentMode = mode
        lastFillRequestCount.incrementAndGet()
        if (currentMode == Mode.EMPTY) {
            callback.onSuccess(null)
            return
        }

        val structure = request.fillContexts.lastOrNull()?.structure
        val fields = extractLoginFields(structure)
        if (fields.usernameId == null && fields.passwordId == null) {
            callback.onSuccess(null)
            return
        }

        val deliver: () -> Unit = {
            if (!cancellationSignal.isCanceled) {
                val response = buildResponse(request, fields, currentMode)
                callback.onSuccess(response)
            }
        }

        if (currentMode == Mode.DELAYED_STALE) {
            Handler(Looper.getMainLooper()).postDelayed(deliver, delayMs)
        } else {
            deliver()
        }
    }

    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) {
        callback.onSuccess()
    }

    private data class LoginIds(val usernameId: AutofillId?, val passwordId: AutofillId?)

    private fun extractLoginFields(structure: AssistStructure?): LoginIds {
        if (structure == null) return LoginIds(null, null)
        var user: AutofillId? = null
        var pass: AutofillId? = null
        fun walk(node: AssistStructure.ViewNode?) {
            if (node == null) return
            val hints = node.autofillHints.orEmpty()
            val id = node.autofillId
            if (id != null) {
                when {
                    hints.any { it.contains("password", ignoreCase = true) } -> if (pass == null) pass = id
                    hints.any { it.contains("user", ignoreCase = true) || it.contains("email", ignoreCase = true) } -> if (user == null) user = id
                    node.htmlInfo?.attributes?.any { attr -> attr.first == "type" && attr.second == "password" } == true -> if (pass == null) pass = id
                    node.htmlInfo?.attributes?.any { attr -> attr.first == "type" && attr.second == "email" } == true -> if (user == null) user = id
                }
            }
            for (i in 0 until node.childCount) {
                walk(node.getChildAt(i))
            }
        }
        for (w in 0 until structure.windowNodeCount) {
            walk(structure.getWindowNodeAt(w).rootViewNode)
        }
        return LoginIds(user, pass)
    }

    @SuppressLint("RestrictedApi")
    private fun buildResponse(
        request: FillRequest,
        fields: LoginIds,
        currentMode: Mode
    ): FillResponse? {
        val primaryId = fields.usernameId ?: fields.passwordId ?: return null
        val inlineSpecs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && currentMode != Mode.NON_INLINE_DROPDOWN) {
            request.inlineSuggestionsRequest?.inlinePresentationSpecs.orEmpty()
        } else {
            emptyList()
        }

        val responseBuilder = FillResponse.Builder()
        if (currentMode == Mode.AUTH_LOCKED && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && inlineSpecs.isNotEmpty()) {
            val pending = PendingIntent.getActivity(
                this,
                404,
                Intent(this, DebugKeyboardMatrixActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val presentation = InlinePresentation(
                InlineSuggestionUi.newContentBuilder(pending)
                    .setTitle("Test Vault Locked")
                    .setSubtitle("Tap to unlock (synthetic)")
                    .build()
                    .slice,
                inlineSpecs.first(),
                false
            )
            val rv = simpleRemoteView("Test Vault Locked")
            responseBuilder.setAuthentication(
                listOfNotNull(fields.usernameId, fields.passwordId).toTypedArray(),
                pending.intentSender,
                rv,
                presentation
            )
            return responseBuilder.build()
        }

        val entries = listOf(
            "demo1@tapwing.test" to "SyntheticPass1!",
            "demo2@tapwing.test" to "SyntheticPass2!",
            "demo3@tapwing.test" to "SyntheticPass3!"
        )
        entries.forEachIndexed { idx, (user, pass) ->
            val ds = Dataset.Builder()
            val rv = simpleRemoteView(user)
            val inlinePresentation = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && inlineSpecs.isNotEmpty()) {
                val spec = inlineSpecs[idx.coerceAtMost(inlineSpecs.lastIndex)]
                makeInlinePresentation(user, "Test", spec, isPinned = false)
            } else null

            if (fields.usernameId != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && inlinePresentation != null) {
                    ds.setValue(fields.usernameId, AutofillValue.forText(user), rv, inlinePresentation)
                } else {
                    ds.setValue(fields.usernameId, AutofillValue.forText(user), rv)
                }
            }
            if (fields.passwordId != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && inlinePresentation != null) {
                    ds.setValue(fields.passwordId, AutofillValue.forText(pass), rv, inlinePresentation)
                } else {
                    ds.setValue(fields.passwordId, AutofillValue.forText(pass), rv)
                }
            }
            responseBuilder.addDataset(ds.build())
        }
        if (fields.usernameId == null && primaryId == fields.passwordId) {
            return responseBuilder.build()
        }
        return responseBuilder.build()
    }

    @RequiresApi(Build.VERSION_CODES.R)
    @SuppressLint("RestrictedApi")
    private fun makeInlinePresentation(
        title: String,
        subtitle: String,
        spec: android.widget.inline.InlinePresentationSpec,
        isPinned: Boolean
    ): InlinePresentation {
        val pending = PendingIntent.getActivity(
            this,
            title.hashCode(),
            Intent(this, DebugKeyboardMatrixActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val slice = InlineSuggestionUi.newContentBuilder(pending)
            .setTitle(title)
            .setSubtitle(subtitle)
            .build()
            .slice
        return InlinePresentation(slice, spec, isPinned)
    }

    private fun simpleRemoteView(label: String): RemoteViews =
        RemoteViews(packageName, android.R.layout.simple_list_item_1).apply {
            setTextViewText(android.R.id.text1, label)
        }

    companion object {
        @Volatile
        var mode: Mode = Mode.MULTI_INLINE

        @Volatile
        var delayMs: Long = 1_200L

        val lastFillRequestCount = AtomicInteger(0)
    }
}
