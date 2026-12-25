// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ui.keyboard

import com.tapwing.keyboard.data.KeyboardLocales
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Pure Kotlin representation of a schema-validated JSON keyboard layout asset
 * stored under `app/src/main/assets/layouts/<code>.json`.
 *
 * Schema v1 fields:
 * - `schemaVersion` (required Int): must equal [LayoutJsonLoader.SUPPORTED_SCHEMA_VERSION].
 * - `code` (required non-blank String): locale or layout code (e.g. `"de"`, `"de_CH"`, `"ar"`).
 * - `variant` (required non-blank String): layout family (e.g. `"qwertz"`, `"qwerty"`, `"azerty"`).
 * - `currency` (required non-blank String): primary currency symbol (e.g. `"€"`, `"$"`, `"CHF"`).
 * - `rtl` (optional Boolean, default `false`): right-to-left script direction flag.
 * - `spaceLabel` (optional non-blank String): defaults to the `SPACE` key label in `bottomRow`.
 * - `bcp47Tag`, `nativeLabel`, `layoutLabel`, `datePattern`, `commaKey` (optional non-blank Strings).
 * - `usesCommaDecimal` (optional Boolean).
 * - `domainAlternates`, `periodAlternates` (optional arrays of distinct non-blank Strings).
 * - `rows` (required): at least 3 non-empty rows of key objects, containing `SHIFT` and `BACKSPACE`.
 * - `extendedRows` (optional): alternate letter rows (e.g. direct umlaut keys) with the same rules.
 * - `bottomRow` (required): at least 3 key objects, containing `SYMBOLS_TOGGLE`, `SPACE`, `PERIOD`, `ENTER`.
 */
data class JsonLayoutSpec(
    val schemaVersion: Int,
    val code: String,
    val variant: String,
    val spaceLabel: String,
    val currency: String,
    val rtl: Boolean = false,
    val bcp47Tag: String? = null,
    val nativeLabel: String? = null,
    val layoutLabel: String? = null,
    val datePattern: String? = null,
    val usesCommaDecimal: Boolean? = null,
    val domainAlternates: List<String> = emptyList(),
    val commaKey: String? = null,
    val periodAlternates: List<String> = emptyList(),
    val rows: List<List<KeySpec>>,
    val extendedRows: List<List<KeySpec>>? = null,
    val bottomRow: List<KeySpec>
)

sealed class LayoutLoadResult {
    data class Success(val spec: JsonLayoutSpec) : LayoutLoadResult()
    data class Failure(val reason: String, val errors: List<String>) : LayoutLoadResult()
}

data class LayoutResolution(
    val spec: JsonLayoutSpec,
    val usedFallback: Boolean,
    val errors: List<String> = emptyList()
)

/**
 * Pure Kotlin, JVM-testable JSON keyboard layout parser, schema validator, and
 * in-memory registry with fallback to built-in DE/EN specs.
 *
 * Intentionally carries no Android imports so layout assets and error paths
 * can be validated directly in JVM unit tests.
 */
object LayoutJsonLoader {

    const val SUPPORTED_SCHEMA_VERSION = 1
    const val ASSETS_DIR = "layouts"
    const val MIN_LETTER_ROWS = 3
    const val MIN_BOTTOM_ROW_KEYS = 3
    const val MIN_KEY_WEIGHT = 0.25f
    const val MAX_KEY_WEIGHT = 10f
    const val MIN_ROW_WEIGHT_TOTAL = 5f
    const val MAX_ROW_WEIGHT_RATIO = 1.5f

    val REQUIRED_LETTER_ACTIONS: Set<KeyActionType> = setOf(
        KeyActionType.SHIFT,
        KeyActionType.BACKSPACE
    )

    val REQUIRED_BOTTOM_ACTIONS: Set<KeyActionType> = setOf(
        KeyActionType.SYMBOLS_TOGGLE,
        KeyActionType.SPACE,
        KeyActionType.PERIOD,
        KeyActionType.ENTER
    )

    private val allowedRootFields = setOf(
        "schemaVersion",
        "code",
        "variant",
        "spaceLabel",
        "currency",
        "rtl",
        "bcp47Tag",
        "nativeLabel",
        "layoutLabel",
        "datePattern",
        "usesCommaDecimal",
        "domainAlternates",
        "commaKey",
        "periodAlternates",
        "rows",
        "extendedRows",
        "bottomRow"
    )

    private val allowedKeyFields = setOf(
        "label",
        "output",
        "hint",
        "weight",
        "type",
        "alternates"
    )

    private val keyActionByName: Map<String, KeyActionType> =
        KeyActionType.entries.associateBy { it.name }

    private val registry = ConcurrentHashMap<String, JsonLayoutSpec>()

    fun parse(rawJson: String): LayoutLoadResult {
        if (rawJson.isBlank()) {
            return failure("Layout JSON is blank")
        }
        val root = try {
            JSONObject(rawJson)
        } catch (e: JSONException) {
            return failure("Invalid JSON syntax: ${e.message ?: "parse error"}")
        }

        val errors = mutableListOf<String>()
        checkUnknownFields(root, allowedRootFields, "root", errors)

        val schemaVersion = readRequiredInt(root, "schemaVersion", errors)
        val code = readRequiredNonBlankString(root, "code", errors)
        val variant = readRequiredNonBlankString(root, "variant", errors)
        val currency = readRequiredNonBlankString(root, "currency", errors)
        val rtl = readOptionalBoolean(root, "rtl", defaultValue = false, errors = errors)
        val bcp47Tag = readOptionalNonBlankString(root, "bcp47Tag", errors)
        val nativeLabel = readOptionalNonBlankString(root, "nativeLabel", errors)
        val layoutLabel = readOptionalNonBlankString(root, "layoutLabel", errors)
        val datePattern = readOptionalNonBlankString(root, "datePattern", errors)
        val usesCommaDecimal = readNullableBoolean(root, "usesCommaDecimal", errors)
        val domainAlternates = readOptionalStringList(root, "domainAlternates", "root", errors)
        val commaKey = readOptionalNonBlankString(root, "commaKey", errors)
        val periodAlternates = readOptionalStringList(root, "periodAlternates", "root", errors)

        val rows = readKeyRows(root, "rows", required = true, errors = errors).orEmpty()
        val extendedRows = readKeyRows(root, "extendedRows", required = false, errors = errors)
        val bottomRow = readKeyRow(root, "bottomRow", required = true, errors = errors).orEmpty()

        val explicitSpaceLabel = readOptionalNonBlankString(root, "spaceLabel", errors)
        val inferredSpaceLabel = bottomRow.firstOrNull { it.type == KeyActionType.SPACE }?.label
        val spaceLabel = explicitSpaceLabel ?: inferredSpaceLabel.orEmpty()

        if (errors.isNotEmpty()) {
            return LayoutLoadResult.Failure(
                reason = "Layout schema validation failed (${errors.size} error(s))",
                errors = errors
            )
        }

        val spec = JsonLayoutSpec(
            schemaVersion = schemaVersion ?: -1,
            code = code.orEmpty(),
            variant = variant.orEmpty(),
            spaceLabel = spaceLabel,
            currency = currency.orEmpty(),
            rtl = rtl,
            bcp47Tag = bcp47Tag,
            nativeLabel = nativeLabel,
            layoutLabel = layoutLabel,
            datePattern = datePattern,
            usesCommaDecimal = usesCommaDecimal,
            domainAlternates = domainAlternates,
            commaKey = commaKey,
            periodAlternates = periodAlternates,
            rows = rows,
            extendedRows = extendedRows,
            bottomRow = bottomRow
        )

        val semanticErrors = validate(spec)
        return if (semanticErrors.isEmpty()) {
            LayoutLoadResult.Success(spec)
        } else {
            LayoutLoadResult.Failure(
                reason = "Layout schema validation failed (${semanticErrors.size} error(s))",
                errors = semanticErrors
            )
        }
    }

    fun validate(spec: JsonLayoutSpec): List<String> {
        val errors = mutableListOf<String>()

        if (spec.schemaVersion != SUPPORTED_SCHEMA_VERSION) {
            errors.add("schemaVersion must be $SUPPORTED_SCHEMA_VERSION, got ${spec.schemaVersion}")
        }
        if (spec.code.isBlank()) errors.add("code must not be blank")
        if (spec.variant.isBlank()) errors.add("variant must not be blank")
        if (spec.currency.isBlank()) errors.add("currency must not be blank")
        if (spec.spaceLabel.isBlank()) errors.add("spaceLabel must not be blank")

        validateOptionalNonBlank(spec.bcp47Tag, "bcp47Tag", errors)
        validateOptionalNonBlank(spec.nativeLabel, "nativeLabel", errors)
        validateOptionalNonBlank(spec.layoutLabel, "layoutLabel", errors)
        validateOptionalNonBlank(spec.datePattern, "datePattern", errors)
        validateOptionalNonBlank(spec.commaKey, "commaKey", errors)
        validateDistinctNonBlankList(spec.domainAlternates, "domainAlternates", errors)
        validateDistinctNonBlankList(spec.periodAlternates, "periodAlternates", errors)

        validateLetterRows(spec.rows, "rows", errors)
        spec.extendedRows?.let { validateLetterRows(it, "extendedRows", errors) }
        validateBottomRow(spec.bottomRow, errors)

        val allRowTotals = buildList {
            spec.rows.forEachIndexed { idx, row ->
                if (row.isNotEmpty()) add("rows[$idx]" to row.sumOf { it.weight.toDouble() }.toFloat())
            }
            if (spec.bottomRow.isNotEmpty()) {
                add("bottomRow" to spec.bottomRow.sumOf { it.weight.toDouble() }.toFloat())
            }
        }
        validateRowWeightBalance(allRowTotals, "layout", errors)

        spec.extendedRows?.let { ext ->
            val extTotals = buildList {
                ext.forEachIndexed { idx, row ->
                    if (row.isNotEmpty()) add("extendedRows[$idx]" to row.sumOf { it.weight.toDouble() }.toFloat())
                }
                if (spec.bottomRow.isNotEmpty()) {
                    add("bottomRow" to spec.bottomRow.sumOf { it.weight.toDouble() }.toFloat())
                }
            }
            validateRowWeightBalance(extTotals, "extendedRows", errors)
        }

        if (spec.code.isNotBlank()) {
            val isKnownRtl = KeyboardLocales.isKnownRtlLanguage(spec.code)
            if (isKnownRtl && !spec.rtl) {
                errors.add("RTL flag must be true for RTL language '${spec.code}'")
            }
            val knownSpec = KeyboardLocales.findSpec(spec.code)
            if (knownSpec != null && knownSpec.isRtl != spec.rtl) {
                errors.add(
                    "RTL flag (${spec.rtl}) does not match locale spec for '${spec.code}' (expected ${knownSpec.isRtl})"
                )
            }
        }

        return errors
    }

    fun resolveOrFallback(
        rawJson: String?,
        locale: String,
        fallbackProvider: (String) -> JsonLayoutSpec = KeyboardLayouts::builtInFallbackSpec
    ): LayoutResolution {
        if (rawJson.isNullOrBlank()) {
            return LayoutResolution(
                spec = fallbackProvider(locale),
                usedFallback = true,
                errors = listOf("Layout JSON for '$locale' is missing or blank")
            )
        }
        return when (val parsed = parse(rawJson)) {
            is LayoutLoadResult.Success -> LayoutResolution(
                spec = parsed.spec,
                usedFallback = false
            )
            is LayoutLoadResult.Failure -> LayoutResolution(
                spec = fallbackProvider(locale),
                usedFallback = true,
                errors = parsed.errors
            )
        }
    }

    fun register(spec: JsonLayoutSpec): List<String> {
        val errors = validate(spec)
        if (errors.isEmpty()) {
            registry[spec.code] = spec
            registry[normalizeKey(spec.code)] = spec
        }
        return errors
    }

    fun registerFromJson(rawJson: String): LayoutLoadResult {
        val result = parse(rawJson)
        if (result is LayoutLoadResult.Success) {
            registry[result.spec.code] = result.spec
            registry[normalizeKey(result.spec.code)] = result.spec
        }
        return result
    }

    fun getRegistered(locale: String): JsonLayoutSpec? {
        registry[locale]?.let { return it }
        return registry[normalizeKey(locale)]
    }

    fun clearRegistry() {
        registry.clear()
    }

    fun loadFromAssetReader(
        assetNames: List<String>,
        readAsset: (String) -> String?
    ): Map<String, LayoutLoadResult> {
        val results = linkedMapOf<String, LayoutLoadResult>()
        for (name in assetNames.sorted()) {
            if (!name.endsWith(".json")) continue
            val content = readAsset("$ASSETS_DIR/$name")
            results[name] = if (content == null) {
                failure("Could not read asset '$ASSETS_DIR/$name'")
            } else {
                registerFromJson(content)
            }
        }
        return results
    }

    fun loadFromDirectory(dir: File): Map<String, LayoutLoadResult> {
        if (!dir.isDirectory) return emptyMap()
        val files = dir.listFiles { file -> file.isFile && file.extension == "json" }
            ?.sortedBy { it.name }
            .orEmpty()
        val results = linkedMapOf<String, LayoutLoadResult>()
        for (file in files) {
            results[file.name] = registerFromJson(file.readText(Charsets.UTF_8))
        }
        return results
    }

    fun toLetterRows(spec: JsonLayoutSpec, showExtendedRows: Boolean): List<List<KeySpec>> {
        val primaryRows = if (showExtendedRows && spec.extendedRows != null) {
            spec.extendedRows
        } else {
            spec.rows
        }
        return primaryRows + listOf(spec.bottomRow)
    }

    private fun normalizeKey(raw: String): String = raw.trim().replace('-', '_').lowercase()

    private fun failure(message: String): LayoutLoadResult.Failure =
        LayoutLoadResult.Failure(reason = message, errors = listOf(message))

    private fun validateLetterRows(
        rows: List<List<KeySpec>>,
        fieldName: String,
        errors: MutableList<String>
    ) {
        if (rows.size < MIN_LETTER_ROWS) {
            errors.add("$fieldName must contain at least $MIN_LETTER_ROWS rows, got ${rows.size}")
        }
        val presentActions = mutableSetOf<KeyActionType>()
        rows.forEachIndexed { rowIndex, row ->
            if (row.isEmpty()) {
                errors.add("$fieldName[$rowIndex] must not be empty")
                return@forEachIndexed
            }
            row.forEachIndexed { keyIndex, key ->
                validateKey(key, "$fieldName[$rowIndex][$keyIndex]", errors)
                presentActions.add(key.type)
            }
        }
        for (required in REQUIRED_LETTER_ACTIONS) {
            if (required !in presentActions) {
                errors.add("$fieldName is missing required action key $required")
            }
        }
    }

    private fun validateBottomRow(bottomRow: List<KeySpec>, errors: MutableList<String>) {
        if (bottomRow.size < MIN_BOTTOM_ROW_KEYS) {
            errors.add("bottomRow must contain at least $MIN_BOTTOM_ROW_KEYS keys, got ${bottomRow.size}")
        }
        val presentActions = mutableSetOf<KeyActionType>()
        bottomRow.forEachIndexed { keyIndex, key ->
            validateKey(key, "bottomRow[$keyIndex]", errors)
            presentActions.add(key.type)
        }
        for (required in REQUIRED_BOTTOM_ACTIONS) {
            if (required !in presentActions) {
                errors.add("bottomRow is missing required action key $required")
            }
        }
    }

    private fun validateKey(key: KeySpec, path: String, errors: MutableList<String>) {
        if (key.label.isBlank()) {
            errors.add("$path.label must not be empty or blank")
        }
        if (key.output.isEmpty()) {
            errors.add("$path.output must not be empty")
        } else if (key.type != KeyActionType.SPACE && key.output.isBlank()) {
            errors.add("$path.output must not be blank for non-SPACE key type ${key.type}")
        }
        val hint = key.hint
        if (hint != null && hint.isBlank()) {
            errors.add("$path.hint must not be blank")
        }
        if (!key.weight.isFinite() || key.weight < MIN_KEY_WEIGHT || key.weight > MAX_KEY_WEIGHT) {
            errors.add("$path.weight must be between $MIN_KEY_WEIGHT and $MAX_KEY_WEIGHT, got ${key.weight}")
        }
        validateDistinctNonBlankList(key.alternates, "$path.alternates", errors)
    }

    private fun validateRowWeightBalance(
        rowTotals: List<Pair<String, Float>>,
        scope: String,
        errors: MutableList<String>
    ) {
        if (rowTotals.isEmpty()) return
        for ((label, total) in rowTotals) {
            if (!total.isFinite() || total < MIN_ROW_WEIGHT_TOTAL) {
                errors.add("$label total weight must be >= $MIN_ROW_WEIGHT_TOTAL, got $total")
            }
        }
        val positiveTotals = rowTotals.map { it.second }.filter { it.isFinite() && it > 0f }
        if (positiveTotals.size >= 2) {
            val minTotal = positiveTotals.min()
            val maxTotal = positiveTotals.max()
            if (maxTotal > minTotal * MAX_ROW_WEIGHT_RATIO) {
                errors.add(
                    "$scope row weights are unbalanced: min=$minTotal, max=$maxTotal (ratio > $MAX_ROW_WEIGHT_RATIO)"
                )
            }
        }
    }

    private fun validateOptionalNonBlank(value: String?, fieldName: String, errors: MutableList<String>) {
        if (value != null && value.isBlank()) {
            errors.add("$fieldName must not be blank")
        }
    }

    private fun validateDistinctNonBlankList(
        values: List<String>,
        fieldName: String,
        errors: MutableList<String>
    ) {
        val seen = mutableSetOf<String>()
        values.forEachIndexed { idx, value ->
            if (value.isBlank()) {
                errors.add("$fieldName[$idx] must not be empty or blank")
            } else if (!seen.add(value)) {
                errors.add("$fieldName contains duplicate value '$value'")
            }
        }
    }

    private fun checkUnknownFields(
        obj: JSONObject,
        allowed: Set<String>,
        path: String,
        errors: MutableList<String>
    ) {
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            if (key !in allowed) {
                errors.add("$path contains unknown field '$key'")
            }
        }
    }

    private fun readRequiredInt(obj: JSONObject, field: String, errors: MutableList<String>): Int? {
        if (!obj.has(field) || obj.isNull(field)) {
            errors.add("$field is required")
            return null
        }
        val raw = obj.get(field)
        return when (raw) {
            is Int -> raw
            is Long -> if (raw in Int.MIN_VALUE..Int.MAX_VALUE) raw.toInt() else {
                errors.add("$field is out of Int range")
                null
            }
            else -> {
                errors.add("$field must be an integer")
                null
            }
        }
    }

    private fun readRequiredNonBlankString(
        obj: JSONObject,
        field: String,
        errors: MutableList<String>
    ): String? {
        if (!obj.has(field) || obj.isNull(field)) {
            errors.add("$field is required")
            return null
        }
        val raw = obj.get(field)
        if (raw !is String) {
            errors.add("$field must be a string")
            return null
        }
        if (raw.isBlank()) {
            errors.add("$field must not be blank")
            return null
        }
        return raw
    }

    private fun readOptionalNonBlankString(
        obj: JSONObject,
        field: String,
        errors: MutableList<String>
    ): String? {
        if (!obj.has(field) || obj.isNull(field)) return null
        val raw = obj.get(field)
        if (raw !is String) {
            errors.add("$field must be a string")
            return null
        }
        if (raw.isBlank()) {
            errors.add("$field must not be blank")
            return null
        }
        return raw
    }

    private fun readOptionalBoolean(
        obj: JSONObject,
        field: String,
        defaultValue: Boolean,
        errors: MutableList<String>
    ): Boolean {
        if (!obj.has(field) || obj.isNull(field)) return defaultValue
        val raw = obj.get(field)
        if (raw !is Boolean) {
            errors.add("$field must be a boolean")
            return defaultValue
        }
        return raw
    }

    private fun readNullableBoolean(
        obj: JSONObject,
        field: String,
        errors: MutableList<String>
    ): Boolean? {
        if (!obj.has(field) || obj.isNull(field)) return null
        val raw = obj.get(field)
        if (raw !is Boolean) {
            errors.add("$field must be a boolean")
            return null
        }
        return raw
    }

    private fun readOptionalStringList(
        obj: JSONObject,
        field: String,
        path: String,
        errors: MutableList<String>
    ): List<String> {
        if (!obj.has(field) || obj.isNull(field)) return emptyList()
        val raw = obj.get(field)
        if (raw !is JSONArray) {
            errors.add("$path.$field must be an array of strings")
            return emptyList()
        }
        val result = mutableListOf<String>()
        for (i in 0 until raw.length()) {
            val item = raw.get(i)
            if (item !is String) {
                errors.add("$path.$field[$i] must be a string")
            } else {
                result.add(item)
            }
        }
        return result
    }

    private fun readKeyRows(
        root: JSONObject,
        field: String,
        required: Boolean,
        errors: MutableList<String>
    ): List<List<KeySpec>>? {
        if (!root.has(field) || root.isNull(field)) {
            if (required) errors.add("$field is required")
            return null
        }
        val rawRows = root.get(field)
        if (rawRows !is JSONArray) {
            errors.add("$field must be an array of rows")
            return null
        }
        val rows = mutableListOf<List<KeySpec>>()
        for (r in 0 until rawRows.length()) {
            val rawRow = rawRows.get(r)
            if (rawRow !is JSONArray) {
                errors.add("$field[$r] must be an array of keys")
                continue
            }
            rows.add(parseKeyArray(rawRow, "$field[$r]", errors))
        }
        return rows
    }

    private fun readKeyRow(
        root: JSONObject,
        field: String,
        required: Boolean,
        errors: MutableList<String>
    ): List<KeySpec>? {
        if (!root.has(field) || root.isNull(field)) {
            if (required) errors.add("$field is required")
            return null
        }
        val rawRow = root.get(field)
        if (rawRow !is JSONArray) {
            errors.add("$field must be an array of keys")
            return null
        }
        return parseKeyArray(rawRow, field, errors)
    }

    private fun parseKeyArray(
        rawRow: JSONArray,
        path: String,
        errors: MutableList<String>
    ): List<KeySpec> {
        val keys = mutableListOf<KeySpec>()
        for (i in 0 until rawRow.length()) {
            val rawKey = rawRow.get(i)
            val keyPath = "$path[$i]"
            if (rawKey !is JSONObject) {
                errors.add("$keyPath must be an object")
                continue
            }
            parseKeyObject(rawKey, keyPath, errors)?.let { keys.add(it) }
        }
        return keys
    }

    private fun parseKeyObject(
        obj: JSONObject,
        path: String,
        errors: MutableList<String>
    ): KeySpec? {
        checkUnknownFields(obj, allowedKeyFields, path, errors)

        val label = if (!obj.has("label") || obj.isNull("label")) {
            errors.add("$path.label is required")
            return null
        } else {
            val raw = obj.get("label")
            if (raw !is String) {
                errors.add("$path.label must be a string")
                return null
            }
            raw
        }

        val output = if (!obj.has("output") || obj.isNull("output")) {
            label
        } else {
            val raw = obj.get("output")
            if (raw !is String) {
                errors.add("$path.output must be a string")
                label
            } else {
                raw
            }
        }

        val hint = if (!obj.has("hint") || obj.isNull("hint")) {
            null
        } else {
            val raw = obj.get("hint")
            if (raw !is String) {
                errors.add("$path.hint must be a string")
                null
            } else {
                raw
            }
        }

        val weight = if (!obj.has("weight") || obj.isNull("weight")) {
            1f
        } else {
            val raw = obj.get("weight")
            if (raw !is Number) {
                errors.add("$path.weight must be a number")
                1f
            } else {
                raw.toFloat()
            }
        }

        val type = if (!obj.has("type") || obj.isNull("type")) {
            KeyActionType.CHAR
        } else {
            val raw = obj.get("type")
            if (raw !is String) {
                errors.add("$path.type must be a string")
                KeyActionType.CHAR
            } else {
                keyActionByName[raw] ?: run {
                    errors.add("$path.type '$raw' is not a valid KeyActionType")
                    KeyActionType.CHAR
                }
            }
        }

        val alternates = readOptionalStringList(obj, "alternates", path, errors)

        return KeySpec(
            label = label,
            output = output,
            hint = hint,
            weight = weight,
            type = type,
            alternates = alternates
        )
    }
}
