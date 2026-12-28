package com.pulsarnav.app.maintenance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.StringReader
import java.time.ZoneOffset

class PennyWiseBackupParserTest {

    private val utc = ZoneOffset.UTC

    @Test
    fun parseJsonBackup_v13NestedSchema_matchesPetrolAndFuelAcrossExpenseAndCredit() {
        val json = """
            {
              "_format": "PennyWise Backup v1.3",
              "_created": "2026-12-26T10:00:00.123456",
              "metadata": {"app_version": "2.28.0", "database_version": 75},
              "database": {
                "unrecognized_sms": [{"body": "ignored {nested} \"quoted\" [1,2,3]"}],
                "account_balances": [{"bank": "IgnoredBank", "balance": "99999.00"}],
                "transactions": [
                  {
                    "id": 101,
                    "amount": "550.25",
                    "merchantName": "Sample Station Alpha",
                    "category": "Petrol",
                    "transactionType": "EXPENSE",
                    "dateTime": "2026-12-20T09:15:30.456",
                    "isDeleted": false,
                    "excludedFromAnalytics": false,
                    "currency": "INR",
                    "smsBody": "CONFIDENTIAL_SMS_NEVER_RETAINED",
                    "transactionHash": "hash-101"
                  },
                  {
                    "id": 102,
                    "amount": "800.00",
                    "merchantName": "Sample Station Beta",
                    "category": "  fuel ",
                    "transactionType": "CREDIT",
                    "dateTime": "2026-12-22T18:30:00",
                    "isDeleted": false,
                    "excludedFromAnalytics": false,
                    "currency": "INR",
                    "transactionHash": "hash-102"
                  },
                  {
                    "id": 103,
                    "amount": "300.00",
                    "merchantName": "Refund Merchant",
                    "category": "PETROL",
                    "transactionType": "INCOME",
                    "dateTime": "2026-12-23T12:00:00",
                    "isDeleted": false,
                    "currency": "INR"
                  },
                  {
                    "id": 104,
                    "amount": "1200.00",
                    "merchantName": "Self Transfer",
                    "category": "fuel",
                    "transactionType": "TRANSFER",
                    "dateTime": "2026-12-23T12:05:00",
                    "isDeleted": false,
                    "currency": "INR"
                  },
                  {
                    "id": 105,
                    "amount": "450.00",
                    "merchantName": "Deleted Fill",
                    "category": "petrol",
                    "transactionType": "EXPENSE",
                    "dateTime": "2026-12-24T08:00:00",
                    "isDeleted": true,
                    "currency": "INR"
                  },
                  {
                    "id": 106,
                    "amount": "450.00",
                    "merchantName": "Excluded Fill",
                    "category": "petrol",
                    "transactionType": "EXPENSE",
                    "dateTime": "2026-12-24T08:30:00",
                    "isDeleted": false,
                    "excludedFromAnalytics": true,
                    "currency": "INR"
                  },
                  {
                    "id": 107,
                    "amount": "50.00",
                    "merchantName": "Foreign Fill",
                    "category": "petrol",
                    "transactionType": "EXPENSE",
                    "dateTime": "2026-12-24T09:00:00.12",
                    "isDeleted": false,
                    "currency": "SGD"
                  },
                  {
                    "id": 108,
                    "amount": "250.00",
                    "merchantName": "Lunch Cafe",
                    "category": "Food",
                    "transactionType": "EXPENSE",
                    "dateTime": "2026-12-24T13:00:00",
                    "isDeleted": false,
                    "currency": "INR"
                  }
                ],
                "chat_messages": [{"text": "ignore me"}]
              },
              "receipts": []
            }
        """.trimIndent()

        val result = PennyWiseBackupParser.parseJsonBackup(
            reader = StringReader(json),
            zoneId = utc,
            expectedCurrency = "INR"
        )
        assertTrue(result is PennyWiseParseResult.Success)
        result as PennyWiseParseResult.Success
        assertEquals(8, result.totalTransactionsScanned)
        assertEquals("2026-12-26T10:00:00.123456", result.backupCreatedAt)
        assertEquals(2, result.matches.size)
        // Sorted newest-first
        assertEquals("pw_102", result.matches[0].stableId)
        assertEquals(800.0, result.matches[0].amount, 0.001)
        assertEquals("pw_101", result.matches[1].stableId)
        assertEquals(550.25, result.matches[1].amount, 0.001)
        assertFalse(result.toString().contains("CONFIDENTIAL_SMS_NEVER_RETAINED"))
    }

    @Test
    fun parseJsonBackup_handlesNullCurrencyAndUnencryptedFormatAndNullCiphertext() {
        val json = """
            {
              "_format": "PennyWise Unencrypted Backup v1.3",
              "ciphertext": null,
              "metadata": {"isEncrypted": false, "app_version": "2.28.0"},
              "database": {
                "transactions": [
                  {"id": 10, "amount": "500.00", "category": "petrol", "transactionType": "EXPENSE", "dateTime": "2026-12-20T10:00:00", "currency": null}
                ]
              }
            }
        """.trimIndent()
        val result = PennyWiseBackupParser.parseJsonBackup(StringReader(json), zoneId = utc, expectedCurrency = "INR")
        assertTrue(result is PennyWiseParseResult.Success)
        result as PennyWiseParseResult.Success
        assertEquals(1, result.matches.size)
        assertEquals("INR", result.matches[0].currency)
        assertEquals("pw_10", result.matches[0].stableId)
    }

    @Test
    fun parseJsonBackup_rejectsTruncatedJsonAndInvalidUnicodeEscape() {
        val truncatedArray = """{"database":{"transactions":[{"id":1,"amount":"500","category":"petrol","transactionType":"EXPENSE","dateTime":"2026-12-01T10:00:00"}"""
        val truncatedRoot = """{"database":{"transactions":[]}"""
        val badUnicode = """{"_format":"\u+041","transactions":[]}"""
        assertTrue(PennyWiseBackupParser.parseJsonBackup(StringReader(truncatedArray)) is PennyWiseParseResult.Invalid)
        assertTrue(PennyWiseBackupParser.parseJsonBackup(StringReader(truncatedRoot)) is PennyWiseParseResult.Invalid)
        assertTrue(PennyWiseBackupParser.parseJsonBackup(StringReader(badUnicode)) is PennyWiseParseResult.Invalid)
    }

    @Test
    fun parseJsonBackup_detectsNestedAndStringEncryptedMarkers() {
        val nestedMeta = """{"metadata":{"isEncrypted":true},"database":{"transactions":[]}}"""
        val nestedDb = """{"database":{"transactions":[],"ciphertext":"abc"}}"""
        val stringBool = """{"isEncrypted":"true","database":{"transactions":[]}}"""
        assertTrue(PennyWiseBackupParser.parseJsonBackup(StringReader(nestedMeta)) is PennyWiseParseResult.Encrypted)
        assertTrue(PennyWiseBackupParser.parseJsonBackup(StringReader(nestedDb)) is PennyWiseParseResult.Encrypted)
        assertTrue(PennyWiseBackupParser.parseJsonBackup(StringReader(stringBool)) is PennyWiseParseResult.Encrypted)
    }

    @Test
    fun parseCsvBackup_rejectsUnclosedQuoteBlankTypeAndEuroComma() {
        val unclosed = "Merchant,Date,Type,Amount,Category\n\"Pump,2026-12-10T10:00:00,EXPENSE,500,petrol"
        assertTrue(PennyWiseBackupParser.parseCsvBackup(StringReader(unclosed), zoneId = utc) is PennyWiseParseResult.Invalid)

        val edgeRows = "Merchant,Timestamp,Type,Amount,Category\n" +
            "BlankTypePump,2026-12-10 10:00:00,,500.00,petrol\n" +
            "EuroPump,1700000000,EXPENSE,\"10,50\",petrol\n" +
            "ValidEpochPump,1700000000,EXPENSE,450.25,fuel\n"
        val res = PennyWiseBackupParser.parseCsvBackup(StringReader(edgeRows), zoneId = utc)
        assertTrue(res is PennyWiseParseResult.Success)
        res as PennyWiseParseResult.Success
        assertEquals(3, res.totalTransactionsScanned)
        assertEquals(1, res.matches.size)
        assertEquals("ValidEpochPump", res.matches[0].merchantLabel)
        assertEquals(1_700_000_000_000L, res.matches[0].timestampMs)
    }

    @Test
    fun parseSafeAmount_rejectsFloatSuffixAndEuroDecimal() {
        assertEquals(null, PennyWiseBackupParser.parseSafeAmount("10,50"))
        assertEquals(null, PennyWiseBackupParser.parseSafeAmount("500f"))
        assertEquals(null, PennyWiseBackupParser.parseSafeAmount("500.0D"))
        assertEquals(1050.5, PennyWiseBackupParser.parseSafeAmount("1,050.50")!!, 0.001)
    }

    @Test
    fun parseJsonBackup_rejectsInvalidAmountsAndAcceptsNullExpectedCurrency() {
        val json = """
            {
              "transactions": [
                {"id": 1, "amount": "0", "category": "petrol", "transactionType": "EXPENSE", "dateTime": "2026-12-01T10:00:00", "currency": "INR"},
                {"id": 2, "amount": "-200", "category": "petrol", "transactionType": "EXPENSE", "dateTime": "2026-12-01T10:00:00", "currency": "INR"},
                {"id": 3, "amount": "NaN", "category": "petrol", "transactionType": "EXPENSE", "dateTime": "2026-12-01T10:00:00", "currency": "INR"},
                {"id": 4, "amount": "500000", "category": "petrol", "transactionType": "EXPENSE", "dateTime": "2026-12-01T10:00:00", "currency": "INR"},
                {"id": 5, "amount": 25.5, "category": "Fuel", "transactionType": "EXPENSE", "dateTime": "2026-12-02T10:00:00", "currency": "SGD"}
              ]
            }
        """.trimIndent()
        val result = PennyWiseBackupParser.parseJsonBackup(StringReader(json), zoneId = utc, expectedCurrency = null)
        assertTrue(result is PennyWiseParseResult.Success)
        result as PennyWiseParseResult.Success
        assertEquals(1, result.matches.size)
        assertEquals("pw_5", result.matches[0].stableId)
        assertEquals("SGD", result.matches[0].currency)
    }

    @Test
    fun parseJsonBackup_detectsEncryptedFormats() {
        val enc1 = """{"_format": "PennyWise Encrypted Backup v1.3", "isEncrypted": true, "ciphertext": "abc"}"""
        val enc2 = """{"salt": "123", "iv": "456", "ciphertext": "xyz"}"""
        assertTrue(PennyWiseBackupParser.parseJsonBackup(StringReader(enc1)) is PennyWiseParseResult.Encrypted)
        assertTrue(PennyWiseBackupParser.parseJsonBackup(StringReader(enc2)) is PennyWiseParseResult.Encrypted)
    }

    @Test
    fun parseJsonBackup_handlesInvalidAndOversizedInputs() {
        assertTrue(PennyWiseBackupParser.parseJsonBackup(StringReader("")) is PennyWiseParseResult.Invalid)
        assertTrue(PennyWiseBackupParser.parseJsonBackup(StringReader("binary-gibberish")) is PennyWiseParseResult.Invalid)
        assertTrue(PennyWiseBackupParser.parseJsonBackup(StringReader("""{"foo": "bar"}""")) is PennyWiseParseResult.Invalid)
        val tiny = """{"transactions": []}"""
        assertTrue(PennyWiseBackupParser.parseJsonBackup(StringReader(tiny), maxChars = 5) is PennyWiseParseResult.Invalid)
    }

    @Test
    fun parseCsvBackup_handlesBomQuotedCommasAndDeterministicIds() {
        val csv = "\uFEFFMerchant,Date,Type,Currency,Amount,Category\r\n" +
            "\"Pump, Main Road\",2026-12-10T11:20:00,EXPENSE,INR,\"1,050.50\",petrol\r\n" +
            "\"Grocery \"\"Mart\"\"\",2026-12-11T12:00:00,EXPENSE,INR,400.00,Food\r\n" +
            "Pump Refund,2026-12-12T12:00:00,INCOME,INR,200.00,fuel\r\n" +
            "Highway Pump,2026-12-13T15:00:00,CREDIT,INR,600.00,FUEL\r\n"

        val res1 = PennyWiseBackupParser.parseCsvBackup(StringReader(csv), zoneId = utc, expectedCurrency = "INR")
        val res2 = PennyWiseBackupParser.parseCsvBackup(StringReader(csv), zoneId = utc, expectedCurrency = "INR")
        assertTrue(res1 is PennyWiseParseResult.Success && res2 is PennyWiseParseResult.Success)
        res1 as PennyWiseParseResult.Success
        res2 as PennyWiseParseResult.Success
        assertEquals(4, res1.totalTransactionsScanned)
        assertEquals(2, res1.matches.size)
        assertEquals("Highway Pump", res1.matches[0].merchantLabel)
        assertEquals("Pump, Main Road", res1.matches[1].merchantLabel)
        assertEquals(1050.50, res1.matches[1].amount, 0.001)
        assertEquals(res1.matches[0].stableId, res2.matches[0].stableId)
        assertEquals(res1.matches[1].stableId, res2.matches[1].stableId)
        assertTrue(res1.matches[0].stableId.startsWith("pw_c_"))
    }

    @Test
    fun computeLiters_guardsInvalidPricesAndRoundsToThreeDecimals() {
        assertEquals(0.0, PennyWiseBackupParser.computeLiters(500.0, 0.0), 0.0001)
        assertEquals(0.0, PennyWiseBackupParser.computeLiters(500.0, -100.0), 0.0001)
        assertEquals(0.0, PennyWiseBackupParser.computeLiters(500.0, Double.NaN), 0.0001)
        assertEquals(0.0, PennyWiseBackupParser.computeLiters(0.0, 104.5), 0.0001)
        assertEquals(4.785, PennyWiseBackupParser.computeLiters(500.0, 104.5), 0.0001)
    }

    @Test
    fun planSync_baselineAndIgnoredAndExistingDeduplication() {
        val t1 = PennyWiseFuelTransaction("pw_1", 500.0, "INR", 1_000_000L, "petrol", "A")
        val t2 = PennyWiseFuelTransaction("pw_2", 700.0, "INR", 2_000_000L, "Fuel", "B")
        val t3 = PennyWiseFuelTransaction("pw_3", 600.0, "INR", 3_000_000L, "petrol", "C")

        // First sync with importPast = false -> baseline only
        val first = PennyWiseBackupParser.planSync(
            matches = listOf(t1, t2),
            hasCompletedBaseline = false,
            seenIds = emptySet(),
            ignoredIds = emptySet(),
            existingEntryIds = emptySet(),
            importPastEntries = false
        )
        assertTrue(first.nextHasCompletedBaseline)
        assertTrue(first.toImport.isEmpty())
        assertEquals(2, first.baselinedCount)
        assertEquals(setOf("pw_1", "pw_2"), first.updatedSeenIds)

        // Second sync sees new t3 -> imports ONLY t3
        val second = PennyWiseBackupParser.planSync(
            matches = listOf(t1, t2, t3),
            hasCompletedBaseline = true,
            seenIds = first.updatedSeenIds,
            ignoredIds = emptySet(),
            existingEntryIds = emptySet(),
            importPastEntries = false
        )
        assertEquals(listOf("pw_3"), second.toImport.map { it.stableId })

        // User tapped "Not NS400Z" on pw_3 and edited pw_2 manually -> even with importPast=true, neither is re-added
        val afterIgnore = PennyWiseBackupParser.planSync(
            matches = listOf(t1, t2, t3),
            hasCompletedBaseline = true,
            seenIds = second.updatedSeenIds,
            ignoredIds = setOf("pw_3"),
            existingEntryIds = setOf("pw_2"),
            importPastEntries = true
        )
        assertEquals(listOf("pw_1"), afterIgnore.toImport.map { it.stableId })
    }

    @Test
    fun buildStableIdAndValidation_sanitizeAndRejectMalformedIds() {
        assertEquals(
            "pw_42",
            PennyWiseBackupParser.buildStableId("42", "hash", 1000L, 500.0, "Pump")
        )
        assertEquals(
            "pw_ab_12",
            PennyWiseBackupParser.buildStableId("ab!@#_12", "hash", 1000L, 500.0, "Pump")
        )
        assertEquals(
            "pw_101",
            PennyWiseBackupParser.buildStableId("101.0", "hash", 1000L, 500.0, "Pump")
        )
        assertTrue(
            PennyWiseBackupParser.buildStableId("0", "uniqueHash", 1000L, 500.0, "Pump").startsWith("pw_h_")
        )
        assertTrue(PennyWiseBackupParser.isValidPennyWiseEntryId("pw_101"))
        assertFalse(PennyWiseBackupParser.isValidPennyWiseEntryId("pw_bad!char"))
        assertFalse(PennyWiseBackupParser.isValidPennyWiseEntryId("uuid-1234"))
        assertFalse(PennyWiseBackupParser.isValidPennyWiseEntryId("pw_"))
        assertFalse(PennyWiseBackupParser.isValidPennyWiseEntryId(null))

        // Duplicate IDs inside one batch are collapsed by planSync
        val dupA = PennyWiseFuelTransaction("pw_dup", 500.0, "INR", 1_000_000L, "petrol", "A")
        val dupB = PennyWiseFuelTransaction("pw_dup", 500.0, "INR", 1_000_000L, "petrol", "A")
        val dedupPlan = PennyWiseBackupParser.planSync(
            matches = listOf(dupA, dupB),
            hasCompletedBaseline = true,
            seenIds = emptySet(),
            ignoredIds = emptySet(),
            existingEntryIds = emptySet(),
            importPastEntries = false
        )
        assertEquals(1, dedupPlan.toImport.size)
    }

    @Test
    fun inferLitersAndPrice_snapsDecimalAmountsToHalfOrFullLitersNearLocalPrice() {
        // Whole rupee amount divides directly (no snapping)
        val whole = PennyWiseBackupParser.inferLitersAndPrice(500.0, 100.88)
        assertFalse(whole.snappedToIncrement)
        assertEquals(4.956, whole.liters, 0.001)
        assertEquals(100.88, whole.pricePerLiter, 0.001)

        // Decimal at exact base price -> 5.0 L
        val exactFull = PennyWiseBackupParser.inferLitersAndPrice(504.40, 100.88)
        assertTrue(exactFull.snappedToIncrement)
        assertEquals(5.0, exactFull.liters, 0.001)
        assertEquals(100.88, exactFull.pricePerLiter, 0.01)

        // Decimal with elevated local pump price -> 5.0 L @ ₹102.10/L
        val elevatedFull = PennyWiseBackupParser.inferLitersAndPrice(510.50, 100.88)
        assertTrue(elevatedFull.snappedToIncrement)
        assertEquals(5.0, elevatedFull.liters, 0.001)
        assertEquals(102.10, elevatedFull.pricePerLiter, 0.01)

        // Half-liter fill (1.5 L) with elevated local price -> 1.5 L @ ₹101.57/L
        val halfElevated = PennyWiseBackupParser.inferLitersAndPrice(152.35, 100.88)
        assertTrue(halfElevated.snappedToIncrement)
        assertEquals(1.5, halfElevated.liters, 0.001)
        assertEquals(101.57, halfElevated.pricePerLiter, 0.01)

        // Asymmetric band prefers elevated 5.0 L (@ ₹106.10, +5.2%) over discounted 5.5 L (@ ₹96.45, -4.4%)
        val higherMarkup = PennyWiseBackupParser.inferLitersAndPrice(530.50, 100.88)
        assertTrue(higherMarkup.snappedToIncrement)
        assertEquals(5.0, higherMarkup.liters, 0.001)
        assertEquals(106.10, higherMarkup.pricePerLiter, 0.01)

        // Sub-1L decimal falls back cleanly without snapping to 1.0 L
        val subOne = PennyWiseBackupParser.inferLitersAndPrice(50.44, 100.88)
        assertFalse(subOne.snappedToIncrement)
        assertEquals(0.5, subOne.liters, 0.001)
        assertEquals(100.88, subOne.pricePerLiter, 0.01)
    }
}
