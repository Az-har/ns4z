package com.pulsarnav.app.debug

import com.pulsarnav.app.maintenance.FuelEconomyCalculator
import com.pulsarnav.app.maintenance.FuelEntry
import com.pulsarnav.app.maintenance.PennyWiseBackupParser
import com.pulsarnav.app.maintenance.PennyWiseParseResult
import com.pulsarnav.app.model.Maneuver
import com.pulsarnav.app.navigation.GoogleTurnByTurnManeuverMapper
import com.pulsarnav.app.protocol.OtcPacketBuilder
import kotlinx.coroutines.CancellationException
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.StringReader
import java.nio.charset.StandardCharsets
import java.time.ZoneOffset

data class SelfTestResult(
    val id: String,
    val name: String,
    val passed: Boolean,
    val detail: String,
    val durationMs: Long
)

/**
 * Deterministic, side-effect-free self-test suite runnable both under JVM unit tests
 * and inside the Android app's Debug Console.
 */
object DiagnosticTestSuite {

    fun runCoreSelfTests(): List<SelfTestResult> {
        return listOf(
            runCheck("PW-JSON-01", "PennyWise JSON v1.3 parsing") {
                val sample = """
                    {
                      "_format": "PennyWise Backup v1.3",
                      "database": {
                        "transactions": [
                          {"id": 1, "amount": "500.00", "category": "Petrol", "transactionType": "EXPENSE", "dateTime": "2026-12-20T09:00:00", "currency": "INR"},
                          {"id": 2, "amount": "750.50", "category": "  fuel ", "transactionType": "CREDIT", "dateTime": "2026-12-21T10:00:00", "currency": "INR"},
                          {"id": 3, "amount": "300.00", "category": "PETROL", "transactionType": "INCOME", "dateTime": "2026-12-22T10:00:00", "currency": "INR"},
                          {"id": 4, "amount": "400.00", "category": "fuel", "transactionType": "EXPENSE", "dateTime": "2026-12-22T11:00:00", "isDeleted": true, "currency": "INR"},
                          {"id": 5, "amount": "200.00", "category": "Food", "transactionType": "EXPENSE", "dateTime": "2026-12-22T12:00:00", "currency": "INR"},
                          {"id": 6, "amount": "15.00", "category": "fuel", "transactionType": "EXPENSE", "dateTime": "2026-12-22T13:00:00", "currency": "USD"}
                        ]
                      }
                    }
                """.trimIndent()
                val res = PennyWiseBackupParser.parseJsonBackup(StringReader(sample), ZoneOffset.UTC, "INR")
                check(res is PennyWiseParseResult.Success) { "Expected Success, got $res" }
                check(res.totalTransactionsScanned == 6) { "scanned=${res.totalTransactionsScanned}" }
                check(res.matches.size == 2) { "matches=${res.matches.size}" }
                "scanned=6 matched=2 ids=${res.matches.map { it.stableId }}"
            },
            runCheck("PW-JSON-02", "Encrypted backup rejection") {
                val enc = """{"_format":"PennyWise Encrypted v1","isEncrypted":true,"ciphertext":"abc123"}"""
                val res = PennyWiseBackupParser.parseJsonBackup(StringReader(enc), ZoneOffset.UTC, "INR")
                check(res is PennyWiseParseResult.Encrypted) { "Expected Encrypted, got $res" }
                "rejected encrypted payload"
            },
            runCheck("PW-CSV-01", "CSV BOM, quotes & validation") {
                val csv = "\uFEFFid,amount,category,transactionType,dateTime,merchant,currency\n" +
                    "10,620.00,Fuel,EXPENSE,2026-12-20T08:00:00,\"HP, Navallur\",INR\n" +
                    "11,300.00,Food,EXPENSE,2026-12-20T09:00:00,\"Cafe\",INR\n"
                val ok = PennyWiseBackupParser.parseCsvBackup(StringReader(csv), ZoneOffset.UTC, "INR")
                check(ok is PennyWiseParseResult.Success && ok.matches.size == 1) { "bad CSV success=$ok" }
                val bad = PennyWiseBackupParser.parseCsvBackup(StringReader("foo,bar\n1,2\n"), ZoneOffset.UTC, "INR")
                check(bad is PennyWiseParseResult.Invalid) { "bad CSV should fail, got $bad" }
                "matched=1 invalid_header=rejected"
            },
            runCheck("PW-PLAN-01", "Baseline & dedupe sync planner") {
                val sample = """
                    {"database":{"transactions":[
                      {"id": 10, "amount": "500", "category": "Petrol", "transactionType": "EXPENSE", "dateTime": "2026-12-20T08:00:00", "currency": "INR"},
                      {"id": 11, "amount": "600", "category": "Fuel", "transactionType": "EXPENSE", "dateTime": "2026-12-21T08:00:00", "currency": "INR"}
                    ]}}
                """.trimIndent()
                val parsed = PennyWiseBackupParser.parseJsonBackup(StringReader(sample), ZoneOffset.UTC, "INR") as PennyWiseParseResult.Success
                val baseline = PennyWiseBackupParser.planSync(parsed.matches, false, emptySet(), emptySet(), emptySet(), false)
                check(baseline.toImport.isEmpty() && baseline.baselinedCount == 2) { "baseline=$baseline" }
                val inc = PennyWiseBackupParser.planSync(parsed.matches, true, setOf("pw_10"), setOf("pw_11"), emptySet(), true)
                check(inc.toImport.map { it.stableId } == listOf("pw_10")) { "ignored leak: ${inc.toImport}" }
                "baseline=2 ignored_kept_out=true"
            },
            runCheck("FUEL-01", "Fuel math & chained km/l") {
                check(PennyWiseBackupParser.computeLiters(0.0, 100.0) == 0.0) { "zero amount failed" }
                check(PennyWiseBackupParser.computeLiters(500.0, Double.NaN) == 0.0) { "NaN price failed" }
                check(PennyWiseBackupParser.computeLiters(500.0, 100.0) == 5.0) { "500/100 != 5.0" }
                val base = FuelEntry("a", 1_000L, 1000.0, 8.0, 800.0, null, true)
                val part = FuelEntry("b", 2_000L, 1150.0, 3.0, 300.0, null, false)
                val close = FuelEntry("c", 3_000L, 1350.0, 7.0, 700.0, null, true)
                val out = FuelEconomyCalculator.recalculateChainedStats(listOf(close, base, part))
                val kmpl = out.first().calculatedKmpl ?: error("missing kmpl")
                check(kotlin.math.abs(kmpl - 35.0) < 0.01) { "kmpl=$kmpl" }
                "5.0L ok • chained=35.0 km/l"
            },
            runCheck("PW-FMT-01", "Format detection & BOM sniff") {
                val bomJson = "\uFEFF  {\"database\":{\"transactions\":[]}}".toByteArray(StandardCharsets.UTF_8)
                val jsonStream = BufferedInputStream(ByteArrayInputStream(bomJson), 16 * 1024)
                check(!PennyWiseBackupParser.detectIsCsvFormat("export.txt", "text/plain", jsonStream)) {
                    "BOM JSON misdetected as CSV"
                }
                val firstAfterReset = jsonStream.read()
                check(firstAfterReset == 0xEF) { "Stream was not reset after sniff: $firstAfterReset" }
                val csvStream = BufferedInputStream(ByteArrayInputStream("id,amount\n1,5\n".toByteArray(StandardCharsets.UTF_8)), 16 * 1024)
                check(PennyWiseBackupParser.detectIsCsvFormat("export.bin", null, csvStream)) {
                    "CSV misdetected as JSON"
                }
                val extOverride = BufferedInputStream(ByteArrayInputStream(ByteArray(0)), 16 * 1024)
                check(PennyWiseBackupParser.detectIsCsvFormat("fuel.CSV", "application/json", extOverride)) {
                    ".CSV extension failed"
                }
                "bom_json=JSON reset=ok csv=CSV"
            },
            runCheck("BLE-01", "OTC 0110 TBT opcode & checksum") {
                val frame = OtcPacketBuilder.buildTbtFrame(
                    type = 1,
                    maneuverIcon = Maneuver.U_TURN_RIGHT.opcode.toInt(),
                    stepMeters = 80,
                    totalMeters = 2000,
                    streetText = "OMR"
                )
                check(frame.size == OtcPacketBuilder.TBT_PACKET_SIZE) { "size=${frame.size}" }
                // NS400Z TFT must NOT add +32 LCD blink offset under 100m
                check((frame[1].toInt() and 0xFF) == Maneuver.U_TURN_RIGHT.opcode.toInt()) {
                    "TFT opcode mutated: ${frame[1].toInt() and 0xFF}"
                }
                val expectedChecksum = (0 until OtcPacketBuilder.TBT_PACKET_SIZE - 1).sumOf { frame[it].toInt() and 0xFF } and 0xFF
                val actualChecksum = frame[OtcPacketBuilder.TBT_PACKET_SIZE - 1].toInt() and 0xFF
                check(actualChecksum == expectedChecksum) { "checksum $actualChecksum != $expectedChecksum" }
                val summary = DebugLogRepository.summarizeBlePacket(frame, "0110")
                check(summary.contains("U_TURN_RIGHT")) { "summary=$summary" }
                check(Maneuver.U_TURN_RIGHT.opcode.toInt() == 80 && Maneuver.U_TURN_LEFT.opcode.toInt() == 79)
                check(Maneuver.ROUNDABOUT_LEFT.opcode.toInt() == 85 && Maneuver.ROUNDABOUT_RIGHT.opcode.toInt() == 78)
                "size=${frame.size}B csum=ok $summary"
            },
            runCheck("GMAP-01", "Google TurnByTurn opcode map") {
                val allValid = (0..65).all { code ->
                    GoogleTurnByTurnManeuverMapper.mapGoogleManeuverCode(code).opcode.toInt() in 66..90
                }
                check(allValid) { "Mapped opcode outside 66..90" }
                check(GoogleTurnByTurnManeuverMapper.mapGoogleManeuverCode(0) == Maneuver.STRAIGHT)
                check(GoogleTurnByTurnManeuverMapper.mapGoogleManeuverCode(14) == Maneuver.U_TURN_RIGHT)
                check(GoogleTurnByTurnManeuverMapper.mapGoogleManeuverCode(15) == Maneuver.U_TURN_LEFT)
                check(GoogleTurnByTurnManeuverMapper.mapGoogleManeuverCode(43) == Maneuver.ROUNDABOUT_LEFT)
                check(GoogleTurnByTurnManeuverMapper.mapGoogleManeuverCode(44) == Maneuver.ROUNDABOUT_RIGHT)
                val step = GoogleTurnByTurnManeuverMapper.toParsedNavigationStep(
                    googleManeuverCode = 47,
                    stepDistanceMeters = 1250,
                    totalDistanceMeters = 4000,
                    timeToFinalDestinationSeconds = 300,
                    instructionText = "At the roundabout, take the 3rd exit",
                    roadName = "A".repeat(50),
                    roundaboutTurnNumber = null
                )
                check(step.roundaboutExit == 3 && step.streetName.length <= 31) { "step=$step" }
                "codes 0..65 valid • clamp=${step.streetName.length}"
            },
            runCheck("DBG-01", "PII redaction preserves metrics") {
                val redacted = DebugLogRepository.redactSensitiveText("Call +91 98765 43210 dist=120 m spd=85 km/h")
                check(!redacted.contains("98765") && redacted.contains("***3210")) { "leak: $redacted" }
                check(redacted.contains("120 m") && redacted.contains("85 km/h")) { "clobbered metrics: $redacted" }
                "masked=***3210 metrics_kept=true"
            }
        )
    }

    fun formatReport(
        checks: List<SelfTestResult>,
        envLines: List<String> = emptyList()
    ): String = buildString {
        val passed = checks.count { it.passed }
        val totalMs = checks.sumOf { it.durationMs }
        appendLine("NS4Z Self-Test Suite: $passed/${checks.size} PASSED (${totalMs}ms)")
        appendLine("----------------------------------------")
        for (c in checks) {
            val status = if (c.passed) "PASS" else "FAIL"
            appendLine("[$status] ${c.id} ${c.name} (${c.durationMs}ms)")
            appendLine("       ${c.detail}")
        }
        if (envLines.isNotEmpty()) {
            appendLine()
            appendLine("Runtime Environment:")
            for (line in envLines) {
                appendLine("• $line")
            }
        }
    }.trimEnd()

    private fun runCheck(id: String, name: String, block: () -> String): SelfTestResult {
        val startNs = System.nanoTime()
        return try {
            val detail = block()
            val ms = (System.nanoTime() - startNs) / 1_000_000L
            SelfTestResult(id, name, passed = true, detail = detail, durationMs = ms)
        } catch (ce: CancellationException) {
            throw ce
        } catch (vm: VirtualMachineError) {
            throw vm
        } catch (t: Throwable) {
            val ms = (System.nanoTime() - startNs) / 1_000_000L
            SelfTestResult(id, name, passed = false, detail = t.message ?: t::class.java.simpleName, durationMs = ms)
        }
    }
}
