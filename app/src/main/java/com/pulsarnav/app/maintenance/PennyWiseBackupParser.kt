package com.pulsarnav.app.maintenance

import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStream
import java.io.Reader
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.round
import kotlin.math.roundToLong

data class PennyWiseFuelTransaction(
    val stableId: String,
    val amount: Double,
    val currency: String,
    val timestampMs: Long,
    val category: String,
    val merchantLabel: String
)

sealed class PennyWiseParseResult {
    data class Success(
        val matches: List<PennyWiseFuelTransaction>,
        val totalTransactionsScanned: Int,
        val backupCreatedAt: String? = null
    ) : PennyWiseParseResult()

    data class Encrypted(val reason: String) : PennyWiseParseResult()

    data class Invalid(val reason: String) : PennyWiseParseResult()
}

data class PennyWiseSyncPlan(
    val toImport: List<PennyWiseFuelTransaction>,
    val updatedSeenIds: Set<String>,
    val nextHasCompletedBaseline: Boolean,
    val baselinedCount: Int
)

data class InferredFuelFill(
    val liters: Double,
    val pricePerLiter: Double,
    val snappedToIncrement: Boolean
)

/**
 * InputStream wrapper enforcing a strict UTF-8 byte ceiling even when SAF providers omit COLUMN_SIZE.
 */
internal class BoundedInputStream(
    private val delegate: InputStream,
    private val maxBytes: Long
) : InputStream() {
    private var bytesRead = 0L

    override fun read(): Int {
        val b = delegate.read()
        if (b >= 0) {
            bytesRead++
            if (bytesRead > maxBytes) {
                throw IOException("Backup exceeds ${(maxBytes / (1024 * 1024))} MB safety limit.")
            }
        }
        return b
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val n = delegate.read(b, off, len)
        if (n > 0) {
            bytesRead += n
            if (bytesRead > maxBytes) {
                throw IOException("Backup exceeds ${(maxBytes / (1024 * 1024))} MB safety limit.")
            }
        }
        return n
    }

    override fun close() = delegate.close()
}

/**
 * Pure-Kotlin parser and deduplication planner for PennyWise AI backups (v1.3 JSON and CSV fallback).
 * Extracts only non-sensitive fuel transaction fields and skips SMS bodies, accounts, and balances.
 */
object PennyWiseBackupParser {

    const val MAX_BACKUP_BYTES: Long = 32L * 1024L * 1024L
    const val MAX_TRANSACTION_AMOUNT: Double = 100_000.0
    const val MAX_MATCHED_ENTRIES: Int = 10_000
    const val ID_PREFIX: String = "pw_"
    private const val MAX_MERCHANT_LEN = 48
    private const val MAX_JSON_OBJECT_CHARS = 256 * 1024
    private const val MAX_SCALAR_STRING_CHARS = 1024
    private const val MAX_CSV_FIELD_CHARS = 64 * 1024

    val FUEL_CATEGORIES: Set<String> = setOf("petrol", "fuel")
    private val SPEND_TYPES: Set<String> = setOf("EXPENSE", "CREDIT")
    private val SAFE_ID_REGEX = Regex("[^A-Za-z0-9_-]")
    private val VALID_ENTRY_ID_REGEX = Regex("^pw_[A-Za-z0-9_-]{1,61}$")
    private val INT_DECIMAL_ID_REGEX = Regex("^([0-9]+)\\.0+$")
    private val CONTROL_AND_BIDI_REGEX = Regex("[\\u0000-\\u001F\\u007F\\u202A-\\u202E\\u2066-\\u2069]+")
    private val AMBIGUOUS_EURO_DECIMAL_REGEX = Regex("^[0-9]+,[0-9]{1,2}$")
    private val TRAILING_FLOAT_SUFFIX_REGEX = Regex("[fFdD]$")
    private val ENCRYPTION_CONTAINER_KEYS = setOf("metadata", "encryption", "crypto")
    private val CIPHERTEXT_KEYS = setOf("ciphertext", "encryptedData", "encrypted_data")

    fun parseJsonBackup(
        reader: Reader,
        zoneId: ZoneId = ZoneId.systemDefault(),
        expectedCurrency: String? = "INR",
        maxChars: Long = MAX_BACKUP_BYTES
    ): PennyWiseParseResult {
        val buffered = reader as? BufferedReader ?: BufferedReader(reader, 16 * 1024)
        var charsRead = 0L

        fun readChar(): Int {
            val c = buffered.read()
            if (c >= 0) {
                charsRead++
                if (charsRead > maxChars) {
                    throw BackupTooLargeException("Backup exceeds ${(maxChars / (1024 * 1024))} MB safety limit.")
                }
            }
            return c
        }

        // Skip optional UTF-8 BOM and leading whitespace
        var first = readChar()
        if (first == '\uFEFF'.code) {
            first = readChar()
        }
        while (first in 0..32) {
            first = readChar()
        }
        if (first < 0) {
            return PennyWiseParseResult.Invalid("Backup file is empty.")
        }
        if (first != '{'.code) {
            return PennyWiseParseResult.Invalid("Backup file is not a valid JSON document.")
        }

        var formatValue: String? = null
        var createdAt: String? = null
        var sawEncryptedFlag = false
        var sawCiphertext = false
        var sawTransactionsArray = false
        var scannedCount = 0
        val matches = ArrayList<PennyWiseFuelTransaction>()

        val stream = JsonStream(::readChar)

        return try {
            while (true) {
                val key = stream.nextObjectKeyOrNull() ?: break
                when (key) {
                    "_format" -> {
                        val value = stream.readStringOrSkip()
                        formatValue = value
                        if (isEncryptedFormatLabel(value)) {
                            sawEncryptedFlag = true
                        }
                    }
                    "_created" -> {
                        createdAt = stream.readStringOrSkip()
                    }
                    "isEncrypted", "encrypted" -> {
                        if (stream.readBooleanOrSkip() == true) {
                            sawEncryptedFlag = true
                        }
                    }
                    in CIPHERTEXT_KEYS -> {
                        if (stream.hasNonEmptyCipherValue()) {
                            sawCiphertext = true
                        }
                    }
                    in ENCRYPTION_CONTAINER_KEYS -> {
                        if (stream.objectContainsEncryptionMarker()) {
                            sawEncryptedFlag = true
                        }
                    }
                    "database" -> {
                        val next = stream.skipWhitespacePeek()
                        if (next == '{'.code) {
                            stream.consumeExpected('{'.code)
                            while (true) {
                                val dbKey = stream.nextObjectKeyOrNull() ?: break
                                when (dbKey) {
                                    "transactions" -> {
                                        sawTransactionsArray = stream.parseTransactionsArray(
                                            zoneId = zoneId,
                                            expectedCurrency = expectedCurrency,
                                            matches = matches,
                                            onScanned = { scannedCount++ }
                                        )
                                    }
                                    "isEncrypted", "encrypted" -> {
                                        if (stream.readBooleanOrSkip() == true) sawEncryptedFlag = true
                                    }
                                    in CIPHERTEXT_KEYS -> {
                                        if (stream.hasNonEmptyCipherValue()) sawCiphertext = true
                                    }
                                    else -> stream.skipValue()
                                }
                            }
                        } else {
                            stream.skipValue()
                        }
                    }
                    "transactions" -> {
                        // Legacy/flat export fallback
                        if (!sawTransactionsArray) {
                            sawTransactionsArray = stream.parseTransactionsArray(
                                zoneId = zoneId,
                                expectedCurrency = expectedCurrency,
                                matches = matches,
                                onScanned = { scannedCount++ }
                            )
                        } else {
                            stream.skipValue()
                        }
                    }
                    else -> stream.skipValue()
                }

                if (sawEncryptedFlag || sawCiphertext) {
                    return PennyWiseParseResult.Encrypted(
                        "PennyWise backup is encrypted. Export an unencrypted backup or CSV to sync."
                    )
                }
            }

            if (sawEncryptedFlag || sawCiphertext || isEncryptedFormatLabel(formatValue)) {
                return PennyWiseParseResult.Encrypted(
                    "PennyWise backup is encrypted. Export an unencrypted backup or CSV to sync."
                )
            }
            if (!sawTransactionsArray) {
                return PennyWiseParseResult.Invalid("Backup JSON does not contain a transactions array.")
            }

            PennyWiseParseResult.Success(
                matches = matches.sortedByDescending { it.timestampMs },
                totalTransactionsScanned = scannedCount,
                backupCreatedAt = createdAt
            )
        } catch (e: BackupTooLargeException) {
            PennyWiseParseResult.Invalid(e.message ?: "Backup file is too large.")
        } catch (_: IOException) {
            PennyWiseParseResult.Invalid("Could not read backup file.")
        } catch (_: Exception) {
            PennyWiseParseResult.Invalid("Backup JSON is malformed.")
        }
    }

    fun parseCsvBackup(
        reader: Reader,
        zoneId: ZoneId = ZoneId.systemDefault(),
        expectedCurrency: String? = "INR",
        maxChars: Long = MAX_BACKUP_BYTES
    ): PennyWiseParseResult {
        val buffered = reader as? BufferedReader ?: BufferedReader(reader, 16 * 1024)
        var charsRead = 0L

        fun checkReadLimit(extra: Int = 1) {
            charsRead += extra
            if (charsRead > maxChars) {
                throw BackupTooLargeException("CSV exceeds ${(maxChars / (1024 * 1024))} MB safety limit.")
            }
        }

        fun readRecord(): List<String>? {
            val fields = ArrayList<String>()
            val current = StringBuilder()
            var inQuotes = false
            var sawAnyChar = false

            while (true) {
                val raw = buffered.read()
                if (raw < 0) {
                    if (inQuotes) {
                        throw IllegalStateException("Unterminated quoted field in CSV")
                    }
                    if (!sawAnyChar) return null
                    fields.add(current.toString())
                    return fields
                }
                checkReadLimit()
                val ch = raw.toChar()
                if (inQuotes) {
                    if (ch == '"') {
                        buffered.mark(1)
                        val next = buffered.read()
                        if (next == '"'.code) {
                            checkReadLimit()
                            if (current.length >= MAX_CSV_FIELD_CHARS) {
                                throw BackupTooLargeException("CSV field exceeds safety limit.")
                            }
                            current.append('"')
                        } else {
                            inQuotes = false
                            if (next >= 0) buffered.reset()
                        }
                    } else {
                        if (current.length >= MAX_CSV_FIELD_CHARS) {
                            throw BackupTooLargeException("CSV field exceeds safety limit.")
                        }
                        current.append(ch)
                    }
                    sawAnyChar = true
                } else {
                    when (ch) {
                        '"' -> {
                            if (current.isEmpty()) {
                                inQuotes = true
                            } else {
                                if (current.length >= MAX_CSV_FIELD_CHARS) {
                                    throw BackupTooLargeException("CSV field exceeds safety limit.")
                                }
                                current.append(ch)
                            }
                            sawAnyChar = true
                        }
                        ',' -> {
                            fields.add(current.toString())
                            current.setLength(0)
                            sawAnyChar = true
                        }
                        '\r' -> {
                            buffered.mark(1)
                            val next = buffered.read()
                            if (next != '\n'.code && next >= 0) {
                                buffered.reset()
                            } else if (next == '\n'.code) {
                                checkReadLimit()
                            }
                            fields.add(current.toString())
                            return fields
                        }
                        '\n' -> {
                            fields.add(current.toString())
                            return fields
                        }
                        else -> {
                            if (current.length >= MAX_CSV_FIELD_CHARS) {
                                throw BackupTooLargeException("CSV field exceeds safety limit.")
                            }
                            current.append(ch)
                            sawAnyChar = true
                        }
                    }
                }
            }
        }

        return try {
            val headerRow = readRecord() ?: return PennyWiseParseResult.Invalid("CSV file is empty.")
            val normalizedHeaders = headerRow.mapIndexed { idx, col ->
                val cleaned = if (idx == 0) col.removePrefix("\uFEFF") else col
                cleaned.trim().lowercase(Locale.US).replace("_", "").replace("-", "").replace(" ", "")
            }

            fun findCol(vararg candidates: String): Int {
                for (c in candidates) {
                    val idx = normalizedHeaders.indexOf(c)
                    if (idx >= 0) return idx
                }
                return -1
            }

            val amountIdx = findCol("amount", "cost", "value")
            val categoryIdx = findCol("category", "categoryname")
            val dateIdx = findCol("datetime", "date", "timestamp")
            val typeIdx = findCol("transactiontype", "type")
            val idIdx = findCol("id", "transactionid", "txid")
            val hashIdx = findCol("transactionhash", "hash")
            val currencyIdx = findCol("currency")
            val merchantIdx = findCol("merchantname", "merchant", "description")
            val deletedIdx = findCol("isdeleted", "deleted")
            val excludedIdx = findCol("excludedfromanalytics")

            if (amountIdx < 0 || categoryIdx < 0 || dateIdx < 0) {
                return PennyWiseParseResult.Invalid("CSV is missing required Amount, Category, or Date columns.")
            }

            val matches = ArrayList<PennyWiseFuelTransaction>()
            var scanned = 0
            while (true) {
                val row = readRecord() ?: break
                if (row.all { it.isBlank() }) continue
                scanned++

                val category = row.getOrNull(categoryIdx)?.trim().orEmpty()
                if (!matchesFuelCategory(category)) continue

                if (isTruthyFlag(row.getOrNull(deletedIdx)) || isTruthyFlag(row.getOrNull(excludedIdx))) continue

                if (typeIdx >= 0) {
                    val typeRaw = row.getOrNull(typeIdx)?.trim().orEmpty()
                    if (!isSpendTransactionType(typeRaw)) continue
                }

                val currency = row.getOrNull(currencyIdx)?.trim().orEmpty().uppercase(Locale.US)
                if (!isCurrencyAccepted(currency, expectedCurrency)) continue

                val amount = parseSafeAmount(row.getOrNull(amountIdx)) ?: continue
                val timestampMs = parseTimestampMs(row.getOrNull(dateIdx), zoneId) ?: continue
                val merchant = sanitizeMerchant(row.getOrNull(merchantIdx))
                val stableId = buildStableId(
                    rawId = row.getOrNull(idIdx),
                    rawHash = row.getOrNull(hashIdx),
                    timestampMs = timestampMs,
                    amount = amount,
                    merchantLabel = merchant
                )

                if (matches.size >= MAX_MATCHED_ENTRIES) {
                    throw BackupTooLargeException("Backup contains too many fuel transactions.")
                }

                matches.add(
                    PennyWiseFuelTransaction(
                        stableId = stableId,
                        amount = amount,
                        currency = currency.ifEmpty { expectedCurrency ?: "INR" },
                        timestampMs = timestampMs,
                        category = category,
                        merchantLabel = merchant
                    )
                )
            }

            PennyWiseParseResult.Success(
                matches = matches.sortedByDescending { it.timestampMs },
                totalTransactionsScanned = scanned
            )
        } catch (e: BackupTooLargeException) {
            PennyWiseParseResult.Invalid(e.message ?: "CSV file is too large.")
        } catch (_: IOException) {
            PennyWiseParseResult.Invalid("Could not read CSV file.")
        } catch (_: Exception) {
            PennyWiseParseResult.Invalid("CSV file is malformed.")
        }
    }

    fun matchesFuelCategory(category: String?): Boolean {
        if (category.isNullOrBlank()) return false
        return category.trim().lowercase(Locale.US) in FUEL_CATEGORIES
    }

    fun isSpendTransactionType(type: String?): Boolean {
        if (type.isNullOrBlank()) return false
        return type.trim().uppercase(Locale.US) in SPEND_TYPES
    }

    private const val LOCAL_PRICE_MIN_FACTOR = 0.97
    private const val LOCAL_PRICE_MAX_FACTOR = 1.08

    /**
     * Infers delivered liters and effective pump price from a transaction amount and local base price.
     * Whole-rupee amounts divide directly by [petrolPricePerLiter].
     * Fractional/decimal amounts (typical of fixed-liter fills like 1.0L, 1.5L, 5.0L) snap to the
     * nearest 0.5L step >= 1.0L whose implied unit price sits near local pricing ([-3%, +8%]),
     * extrapolating elevated local pump prices instead of under- or over-estimating liters.
     */
    fun inferLitersAndPrice(amount: Double, petrolPricePerLiter: Double): InferredFuelFill {
        if (!amount.isFinite() || amount <= 0.0) return InferredFuelFill(0.0, 0.0, false)
        if (!petrolPricePerLiter.isFinite() || petrolPricePerLiter <= 0.0) return InferredFuelFill(0.0, 0.0, false)
        val raw = amount / petrolPricePerLiter
        if (!raw.isFinite() || raw <= 0.0) return InferredFuelFill(0.0, 0.0, false)

        val hasDecimalAmount = abs(amount - round(amount)) >= 0.005
        if (hasDecimalAmount) {
            val minPrice = petrolPricePerLiter * LOCAL_PRICE_MIN_FACTOR
            val maxPrice = petrolPricePerLiter * LOCAL_PRICE_MAX_FACTOR
            val minHalf = max(2, floor(raw * 2.0).toInt() - 1)
            val maxHalf = ceil(raw * 2.0).toInt() + 1

            var bestHalf = -1
            var bestPrice = 0.0
            var bestDiff = Double.POSITIVE_INFINITY
            for (half in minHalf..maxHalf) {
                val q = half * 0.5
                val implied = amount / q
                if (implied in minPrice..maxPrice) {
                    val diff = abs(implied - petrolPricePerLiter)
                    val isWhole = (half % 2) == 0
                    val bestIsWhole = bestHalf > 0 && (bestHalf % 2) == 0
                    if (diff < bestDiff - 1e-6 || (abs(diff - bestDiff) <= 1e-6 && isWhole && !bestIsWhole)) {
                        bestDiff = diff
                        bestHalf = half
                        bestPrice = implied
                    }
                }
            }
            if (bestHalf >= 2) {
                val roundedPrice = (bestPrice * 100.0).roundToLong() / 100.0
                return InferredFuelFill(
                    liters = bestHalf * 0.5,
                    pricePerLiter = roundedPrice,
                    snappedToIncrement = true
                )
            }
        }

        val roundedLiters = (raw * 1000.0).roundToLong() / 1000.0
        return InferredFuelFill(
            liters = roundedLiters,
            pricePerLiter = petrolPricePerLiter,
            snappedToIncrement = false
        )
    }

    fun computeLiters(amount: Double, petrolPricePerLiter: Double): Double {
        return inferLitersAndPrice(amount, petrolPricePerLiter).liters
    }

    fun planSync(
        matches: List<PennyWiseFuelTransaction>,
        hasCompletedBaseline: Boolean,
        seenIds: Set<String>,
        ignoredIds: Set<String>,
        existingEntryIds: Set<String>,
        importPastEntries: Boolean
    ): PennyWiseSyncPlan {
        val uniqueMatches = matches.distinctBy { it.stableId }
        val nextSeen = HashSet<String>(seenIds.size + uniqueMatches.size)
        nextSeen.addAll(seenIds)
        for (tx in uniqueMatches) {
            nextSeen.add(tx.stableId)
        }

        if (!hasCompletedBaseline && !importPastEntries) {
            return PennyWiseSyncPlan(
                toImport = emptyList(),
                updatedSeenIds = nextSeen,
                nextHasCompletedBaseline = true,
                baselinedCount = uniqueMatches.size
            )
        }

        val toImport = uniqueMatches.filter { tx ->
            if (tx.stableId in ignoredIds || tx.stableId in existingEntryIds) {
                false
            } else if (importPastEntries) {
                true
            } else {
                tx.stableId !in seenIds
            }
        }

        return PennyWiseSyncPlan(
            toImport = toImport,
            updatedSeenIds = nextSeen,
            nextHasCompletedBaseline = true,
            baselinedCount = 0
        )
    }

    fun isValidPennyWiseEntryId(entryId: String?): Boolean {
        if (entryId.isNullOrBlank()) return false
        return VALID_ENTRY_ID_REGEX.matches(entryId)
    }

    private const val MAX_FORMAT_SNIFF_BYTES = (16 * 1024) - 1

    internal fun detectIsCsvFormat(
        displayName: String,
        mimeType: String?,
        stream: BufferedInputStream
    ): Boolean {
        val lowerName = displayName.lowercase(Locale.US)
        if (lowerName.endsWith(".csv")) return true
        if (lowerName.endsWith(".pennywisebackup") || lowerName.endsWith(".json")) return false
        if (mimeType != null && mimeType.contains("csv", ignoreCase = true)) return true
        // Sniff first non-BOM/non-whitespace byte within mark limit so reset() always restores offset 0
        stream.mark(16 * 1024)
        return try {
            var readCount = 0
            fun readBounded(): Int {
                if (readCount >= MAX_FORMAT_SNIFF_BYTES) return -2
                readCount++
                return stream.read()
            }
            var b = readBounded()
            if (b == 0xEF) {
                val b2 = readBounded()
                val b3 = readBounded()
                b = if (b2 == 0xBB && b3 == 0xBF) readBounded() else 0xEF
            }
            while (b in 0..32) {
                b = readBounded()
            }
            // -2 means sniff limit reached on pure whitespace; leave as JSON so parser evaluates from offset 0
            b != '{'.code && b >= 0
        } finally {
            try {
                stream.reset()
            } catch (_: Exception) {}
        }
    }

    private fun isEncryptedFormatLabel(value: String?): Boolean {
        if (value.isNullOrBlank()) return false
        return value.contains("encrypt", ignoreCase = true) &&
            !value.contains("unencrypt", ignoreCase = true)
    }

    private fun isTruthyFlag(raw: String?): Boolean {
        val v = raw?.trim()?.lowercase(Locale.US) ?: return false
        return v == "true" || v == "1" || v == "yes"
    }

    private fun JSONObject.optNullableString(key: String): String {
        if (!has(key) || isNull(key)) return ""
        return optString(key, "")
    }

    private fun JSONObject.optFlexibleBoolean(key: String): Boolean {
        if (!has(key) || isNull(key)) return false
        val value = opt(key)
        return when (value) {
            is Boolean -> value
            is Number -> value.toInt() != 0
            is String -> isTruthyFlag(value)
            else -> false
        }
    }

    private fun parseTransactionObject(
        rawJson: String,
        zoneId: ZoneId,
        expectedCurrency: String?
    ): PennyWiseFuelTransaction? {
        val obj = try {
            JSONObject(rawJson)
        } catch (_: Exception) {
            return null
        }

        val category = obj.optNullableString("category")
        if (!matchesFuelCategory(category)) return null

        if (obj.optFlexibleBoolean("isDeleted")) return null
        if (obj.optFlexibleBoolean("excludedFromAnalytics")) return null

        val type = obj.optNullableString("transactionType")
        if (!isSpendTransactionType(type)) return null

        val currency = obj.optNullableString("currency").trim().uppercase(Locale.US)
        if (!isCurrencyAccepted(currency, expectedCurrency)) return null

        val amount = if (obj.has("amount") && !obj.isNull("amount")) {
            parseSafeAmount(obj.opt("amount")?.toString())
        } else {
            null
        } ?: return null

        val timestampMs = parseTimestampMs(obj.optNullableString("dateTime"), zoneId) ?: return null

        val rawId = if (obj.has("id") && !obj.isNull("id")) obj.opt("id")?.toString() else null
        val rawHash = obj.optNullableString("transactionHash").ifBlank { null }
        val merchant = sanitizeMerchant(obj.optNullableString("merchantName"))

        val stableId = buildStableId(
            rawId = rawId,
            rawHash = rawHash,
            timestampMs = timestampMs,
            amount = amount,
            merchantLabel = merchant
        )

        return PennyWiseFuelTransaction(
            stableId = stableId,
            amount = amount,
            currency = currency.ifEmpty { expectedCurrency ?: "INR" },
            timestampMs = timestampMs,
            category = category.trim(),
            merchantLabel = merchant
        )
    }

    private fun isCurrencyAccepted(currency: String, expectedCurrency: String?): Boolean {
        if (expectedCurrency.isNullOrBlank() || currency.isBlank()) return true
        return currency.equals(expectedCurrency, ignoreCase = true)
    }

    internal fun parseSafeAmount(raw: String?): Double? {
        if (raw.isNullOrBlank()) return null
        val trimmed = raw.trim()
        if (AMBIGUOUS_EURO_DECIMAL_REGEX.matches(trimmed)) return null
        if (TRAILING_FLOAT_SUFFIX_REGEX.containsMatchIn(trimmed)) return null
        val cleaned = trimmed.replace(",", "")
        val value = cleaned.toDoubleOrNull() ?: return null
        if (!value.isFinite() || value <= 0.0 || value > MAX_TRANSACTION_AMOUNT) return null
        return value
    }

    internal fun parseTimestampMs(raw: String?, zoneId: ZoneId): Long? {
        if (raw.isNullOrBlank()) return null
        val s = raw.trim()
        if (s.all { it.isDigit() } && s.length in 10..13) {
            val numeric = s.toLongOrNull() ?: return null
            val ms = if (s.length == 10) numeric * 1000L else numeric
            return if (ms > 0L) ms else null
        }
        val isoNormalized = if (s.length >= 19 && s[10] == ' ') s.replaceFirst(' ', 'T') else s
        val epochMs = try {
            LocalDateTime.parse(isoNormalized).atZone(zoneId).toInstant().toEpochMilli()
        } catch (_: Exception) {
            try {
                OffsetDateTime.parse(isoNormalized).toInstant().toEpochMilli()
            } catch (_: Exception) {
                try {
                    Instant.parse(isoNormalized).toEpochMilli()
                } catch (_: Exception) {
                    try {
                        LocalDate.parse(isoNormalized).atStartOfDay(zoneId).toInstant().toEpochMilli()
                    } catch (_: Exception) {
                        return null
                    }
                }
            }
        }
        return if (epochMs > 0L) epochMs else null
    }

    private fun sanitizeMerchant(raw: String?): String {
        if (raw.isNullOrBlank()) return "Fuel station"
        return raw.replace(CONTROL_AND_BIDI_REGEX, " ")
            .trim()
            .take(MAX_MERCHANT_LEN)
            .ifEmpty { "Fuel station" }
    }

    internal fun buildStableId(
        rawId: String?,
        rawHash: String?,
        timestampMs: Long,
        amount: Double,
        merchantLabel: String
    ): String {
        val trimmedId = rawId?.trim().orEmpty()
        val normalizedId = INT_DECIMAL_ID_REGEX.matchEntire(trimmedId)?.groupValues?.get(1) ?: trimmedId
        val cleanedId = normalizedId.replace(SAFE_ID_REGEX, "").take(48)
        if (cleanedId.isNotEmpty() && cleanedId != "0") {
            return "$ID_PREFIX$cleanedId"
        }
        if (!rawHash.isNullOrBlank()) {
            return "${ID_PREFIX}h_${sha256Prefix16(rawHash.trim())}"
        }
        val paise = (amount * 100.0).roundToLong()
        val fingerprint = "$timestampMs|$paise|${merchantLabel.lowercase(Locale.US)}"
        return "${ID_PREFIX}c_${sha256Prefix16(fingerprint)}"
    }

    private fun sha256Prefix16(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(StandardCharsets.UTF_8))
        val sb = StringBuilder(16)
        for (i in 0 until 8) {
            sb.append(String.format(Locale.US, "%02x", digest[i]))
        }
        return sb.toString()
    }

    private class BackupTooLargeException(message: String) : RuntimeException(message)

    /**
     * Minimal streaming JSON helper so multi-MB unrelated tables (SMS, account_balances, chat)
     * are skipped byte-by-byte without allocating DOM trees.
     */
    private class JsonStream(private val nextCharFn: () -> Int) {
        private var pushback: Int = -1

        private fun nextChar(): Int {
            if (pushback >= 0) {
                val c = pushback
                pushback = -1
                return c
            }
            return nextCharFn()
        }

        private fun unread(c: Int) {
            if (c >= 0) pushback = c
        }

        fun skipWhitespacePeek(): Int {
            var c = nextChar()
            while (c in 0..32) {
                c = nextChar()
            }
            unread(c)
            return c
        }

        fun consumeExpected(expected: Int) {
            var c = nextChar()
            while (c in 0..32) {
                c = nextChar()
            }
            if (c != expected) {
                throw IllegalStateException("Unexpected JSON token")
            }
        }

        fun nextObjectKeyOrNull(): String? {
            while (true) {
                val c = nextChar()
                if (c < 0) throw IllegalStateException("Unterminated JSON object")
                if (c in 0..32 || c == ','.code) continue
                if (c == '}'.code) return null
                if (c == '"'.code) {
                    val key = readQuotedStringContents(MAX_SCALAR_STRING_CHARS)
                    consumeExpected(':'.code)
                    return key
                }
                throw IllegalStateException("Expected object key")
            }
        }

        fun readStringOrSkip(): String? {
            val c = skipWhitespacePeek()
            return if (c == '"'.code) {
                nextChar()
                readQuotedStringContents(MAX_SCALAR_STRING_CHARS)
            } else {
                skipValue()
                null
            }
        }

        fun readBooleanOrSkip(): Boolean? {
            val c = skipWhitespacePeek()
            return when (c) {
                't'.code, 'f'.code -> {
                    when (readBareToken()) {
                        "true" -> true
                        "false" -> false
                        else -> null
                    }
                }
                '"'.code -> {
                    nextChar()
                    when (readQuotedStringContents(MAX_SCALAR_STRING_CHARS).trim().lowercase(Locale.US)) {
                        "true", "1" -> true
                        "false", "0" -> false
                        else -> null
                    }
                }
                else -> {
                    skipValue()
                    null
                }
            }
        }

        fun hasNonEmptyCipherValue(): Boolean {
            val c = skipWhitespacePeek()
            return when (c) {
                '"'.code -> {
                    nextChar()
                    readQuotedStringContents(MAX_SCALAR_STRING_CHARS).isNotBlank()
                }
                '{'.code -> {
                    nextChar()
                    skipContainer('{'.code, '}'.code)
                    true
                }
                else -> {
                    skipValue()
                    false
                }
            }
        }

        fun objectContainsEncryptionMarker(): Boolean {
            if (skipWhitespacePeek() != '{'.code) {
                skipValue()
                return false
            }
            consumeExpected('{'.code)
            var found = false
            while (true) {
                val key = nextObjectKeyOrNull() ?: break
                when (key) {
                    "isEncrypted", "encrypted" -> {
                        if (readBooleanOrSkip() == true) found = true
                    }
                    in CIPHERTEXT_KEYS -> {
                        if (hasNonEmptyCipherValue()) found = true
                    }
                    else -> skipValue()
                }
            }
            return found
        }

        fun parseTransactionsArray(
            zoneId: ZoneId,
            expectedCurrency: String?,
            matches: MutableList<PennyWiseFuelTransaction>,
            onScanned: () -> Unit
        ): Boolean {
            if (skipWhitespacePeek() != '['.code) {
                skipValue()
                return false
            }
            consumeExpected('['.code)
            while (true) {
                var c = nextChar()
                while (c in 0..32 || c == ','.code) {
                    c = nextChar()
                }
                if (c < 0) throw IllegalStateException("Unterminated transactions array")
                if (c == ']'.code) break
                if (c == '{'.code) {
                    val objRaw = captureObjectAfterOpenBrace()
                    onScanned()
                    if (objRaw != null) {
                        val parsed = parseTransactionObject(objRaw, zoneId, expectedCurrency)
                        if (parsed != null) {
                            if (matches.size >= MAX_MATCHED_ENTRIES) {
                                throw BackupTooLargeException("Backup contains too many fuel transactions.")
                            }
                            matches.add(parsed)
                        }
                    }
                } else {
                    unread(c)
                    skipValue()
                }
            }
            return true
        }

        fun skipValue() {
            var c = nextChar()
            while (c in 0..32) {
                c = nextChar()
            }
            if (c < 0) return
            when (c) {
                '"'.code -> skipQuotedStringContents()
                '{'.code -> skipContainer('{'.code, '}'.code)
                '['.code -> skipContainer('['.code, ']'.code)
                else -> readBareToken()
            }
        }

        private fun readQuotedStringContents(maxLen: Int): String {
            val sb = StringBuilder()
            while (true) {
                val c = nextChar()
                if (c < 0) throw IllegalStateException("Unterminated string")
                if (c == '"'.code) return sb.toString()
                if (sb.length >= maxLen) {
                    throw BackupTooLargeException("JSON scalar string exceeds safety limit.")
                }
                if (c == '\\'.code) {
                    val esc = nextChar()
                    if (esc < 0) throw IllegalStateException("Unterminated escape")
                    when (esc) {
                        '"'.code -> sb.append('"')
                        '\\'.code -> sb.append('\\')
                        '/'.code -> sb.append('/')
                        'b'.code -> sb.append('\b')
                        'f'.code -> sb.append('\u000C')
                        'n'.code -> sb.append('\n')
                        'r'.code -> sb.append('\r')
                        't'.code -> sb.append('\t')
                        'u'.code -> {
                            var codePoint = 0
                            for (i in 0 until 4) {
                                val h = nextChar()
                                if (h < 0) throw IllegalStateException("Unterminated unicode escape")
                                val digit = h.toChar().digitToIntOrNull(16)
                                    ?: throw IllegalStateException("Invalid unicode escape")
                                codePoint = (codePoint shl 4) or digit
                            }
                            sb.append(codePoint.toChar())
                        }
                        else -> sb.append(esc.toChar())
                    }
                } else {
                    sb.append(c.toChar())
                }
            }
        }

        private fun skipQuotedStringContents() {
            var escaped = false
            while (true) {
                val c = nextChar()
                if (c < 0) throw IllegalStateException("Unterminated string")
                if (escaped) {
                    escaped = false
                } else if (c == '\\'.code) {
                    escaped = true
                } else if (c == '"'.code) {
                    return
                }
            }
        }

        private fun skipContainer(openCh: Int, closeCh: Int) {
            var depth = 1
            var inString = false
            var escaped = false
            while (depth > 0) {
                val c = nextChar()
                if (c < 0) throw IllegalStateException("Unterminated JSON container")
                if (inString) {
                    if (escaped) {
                        escaped = false
                    } else if (c == '\\'.code) {
                        escaped = true
                    } else if (c == '"'.code) {
                        inString = false
                    }
                } else {
                    when (c) {
                        '"'.code -> inString = true
                        openCh -> depth++
                        closeCh -> depth--
                    }
                }
            }
        }

        private fun captureObjectAfterOpenBrace(): String? {
            val sb = StringBuilder(512)
            sb.append('{')
            var depth = 1
            var inString = false
            var escaped = false
            var overflow = false
            while (depth > 0) {
                val c = nextChar()
                if (c < 0) throw IllegalStateException("Unterminated transaction object")
                if (!overflow) {
                    if (sb.length < MAX_JSON_OBJECT_CHARS) {
                        sb.append(c.toChar())
                    } else {
                        overflow = true
                        sb.setLength(0)
                    }
                }
                if (inString) {
                    if (escaped) {
                        escaped = false
                    } else if (c == '\\'.code) {
                        escaped = true
                    } else if (c == '"'.code) {
                        inString = false
                    }
                } else {
                    when (c) {
                        '"'.code -> inString = true
                        '{'.code -> depth++
                        '}'.code -> depth--
                    }
                }
            }
            return if (overflow) null else sb.toString()
        }

        private fun readBareToken(): String {
            val sb = StringBuilder(16)
            while (true) {
                val c = nextChar()
                if (c < 0) return sb.toString()
                if (c in 0..32 || c == ','.code || c == '}'.code || c == ']'.code) {
                    unread(c)
                    return sb.toString()
                }
                if (sb.length < 64) {
                    sb.append(c.toChar())
                }
            }
        }
    }
}
