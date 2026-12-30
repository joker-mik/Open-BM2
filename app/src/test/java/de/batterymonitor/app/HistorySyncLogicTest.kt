package de.batterymonitor.app

import de.batterymonitor.app.protocol.HistorySample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HistorySyncLogicTest {
    private fun sample(slot: Int, raw: Long, voltage: Float = 12.5f) =
        HistorySample(slot, voltage, 1, 0x111, 2.73f, 1, raw)

    private fun stored(index: Int, raw: Long, generation: Int = 1, newestAt: Long = 1_000_000L) =
        StoredHistoryPoint(
            deviceAddress = "AA:BB:CC:DD:EE:FF",
            deviceSerial = "AABBCCDDEEFF",
            generation = generation,
            timeMillis = newestAt - index * HISTORY_SLOT_MILLIS,
            voltage = 12.5f,
            estimatedSoc = 60f,
            socCurveFingerprint = "test-curve",
            unknownNibble = 1,
            secondaryRaw = 0x111,
            secondaryVoltage = 2.73f,
            startVoltage = null,
            startRating = null,
            eventType = 1,
            rawValue = raw,
            firstSeenAtMillis = newestAt,
            lastSeenAtMillis = newestAt,
        )

    @Test fun confirmedOverlapKeepsGenerationAndOnlyInsertsNewPrefix() {
        val oldRaw = (100L..109L).toList()
        val existing = oldRaw.mapIndexed { index, raw -> stored(index, raw) }
        val incoming = (listOf(200L, 201L, 202L) + oldRaw)
            .mapIndexed { index, raw -> sample(index, raw) }

        val plan = planHistoryMerge(
            samplesNewestFirst = incoming,
            existingNewestFirst = existing,
            latestGeneration = HistoryGenerationMeta(1, 10, 900_000L),
            deviceCount = 13,
            syncAtMillis = 2_000_000L,
        )

        assertFalse(plan.newGeneration)
        assertFalse(plan.resetDetected)
        assertEquals(1, plan.generation)
        assertEquals(3, plan.samplesToInsert.size)
        assertEquals(3, plan.overlap?.newIndex)
        assertEquals(existing.first().timeMillis + 3 * HISTORY_SLOT_MILLIS, plan.anchorMillis)
    }

    @Test fun slotIndexGapsRemainGapsInAssignedTimestamps() {
        val incoming = listOf(
            sample(0, 10L),
            sample(2, 11L),
            sample(3, 12L),
        )
        val plan = planHistoryMerge(
            incoming,
            emptyList(),
            null,
            deviceCount = 3,
            syncAtMillis = 1_000_000L,
            estimatedAnchorMillis = 1_000_000L,
        )
        assertEquals(
            listOf(1_000_000L, 1_000_000L - 2 * HISTORY_SLOT_MILLIS, 1_000_000L - 3 * HISTORY_SLOT_MILLIS),
            plan.samplesToInsert.map { it.second },
        )
    }

    @Test fun repeatedVoltageDoesNotMatterWhenRawSequenceConfirmsOverlap() {
        val existing = (1L..8L).mapIndexed { index, raw -> stored(index, raw, newestAt = 5_000_000L) }
        val incoming = (listOf(99L, 98L) + (1L..8L))
            .mapIndexed { index, raw -> sample(index, raw, voltage = 12.5f) }
        val overlap = findHistoryOverlap(incoming, existing, expectedNewSamples = 2)
        assertEquals(2, overlap?.newIndex)
        assertTrue((overlap?.length ?: 0) >= 6)
    }

    @Test fun countDeltaUsesProtocolSlotIndexWhenZeroSlotsWereSkipped() {
        val existing = (1L..8L).mapIndexed { index, raw -> stored(index, raw) }
        val incoming = listOf(
            sample(0, 90L),
            sample(2, 91L),
        ) + (1L..8L).mapIndexed { offset, raw -> sample(offset + 3, raw) }

        val plan = planHistoryMerge(
            incoming,
            existing,
            HistoryGenerationMeta(1, 8, 900_000L),
            deviceCount = 11,
            syncAtMillis = 2_000_000L,
        )

        assertFalse(plan.newGeneration)
        assertEquals(2, plan.samplesToInsert.size)
        assertEquals(3, plan.overlap?.let { incoming[it.newIndex].slotIndex })
    }

    @Test fun deviceCountDecreaseStartsNewGeneration() {
        val existing = (1L..8L).mapIndexed { index, raw -> stored(index, raw) }
        val incoming = (50L..55L).mapIndexed { index, raw -> sample(index, raw) }

        val plan = planHistoryMerge(
            incoming,
            existing,
            HistoryGenerationMeta(4, 120, 900_000L),
            deviceCount = 6,
            syncAtMillis = 2_000_000L,
        )

        assertTrue(plan.newGeneration)
        assertTrue(plan.resetDetected)
        assertEquals(5, plan.generation)
        assertEquals("device_count_decreased", plan.reason)
        assertEquals(incoming.size, plan.samplesToInsert.size)
    }

    @Test fun missingOverlapStartsNewGenerationEvenWhenCountDidNotFall() {
        val existing = (1L..8L).mapIndexed { index, raw -> stored(index, raw, generation = 2) }
        val incoming = (500L..509L).mapIndexed { index, raw -> sample(index, raw) }

        val plan = planHistoryMerge(
            incoming,
            existing,
            HistoryGenerationMeta(2, 8, 900_000L),
            deviceCount = 10,
            syncAtMillis = 2_000_000L,
        )

        assertTrue(plan.newGeneration)
        assertTrue(plan.resetDetected)
        assertEquals(3, plan.generation)
        assertEquals("no_confirmed_overlap", plan.reason)
    }

    @Test fun unchangedDumpCreatesNoDuplicates() {
        val raws = (1L..8L).toList()
        val existing = raws.mapIndexed { index, raw -> stored(index, raw) }
        val incoming = raws.mapIndexed { index, raw -> sample(index, raw) }

        val plan = planHistoryMerge(
            incoming,
            existing,
            HistoryGenerationMeta(1, 8, 900_000L),
            deviceCount = 8,
            syncAtMillis = 2_000_000L,
        )

        assertFalse(plan.newGeneration)
        assertEquals(0, plan.samplesToInsert.size)
        assertEquals(0, plan.overlap?.newIndex)
        assertTrue(plan.timeCorrections.isEmpty())
    }

    @Test fun firstSamplesAfterEmptySyncReuseEmptyGeneration() {
        val incoming = (20L..27L).mapIndexed { index, raw -> sample(index, raw) }
        val plan = planHistoryMerge(
            incoming,
            emptyList(),
            HistoryGenerationMeta(3, 0, 900_000L),
            deviceCount = 8,
            syncAtMillis = 2_000_000L,
        )
        assertFalse(plan.newGeneration)
        assertEquals(3, plan.generation)
        assertEquals(incoming.size, plan.samplesToInsert.size)
        assertEquals("first_samples_after_empty_sync", plan.reason)
    }

    @Test fun ringBufferAdvanceCanMatchWhenDeviceCountStaysConstant() {
        val old = (10L..19L).toList()
        val existing = old.mapIndexed { index, raw -> stored(index, raw) }
        val incomingRaw = listOf(30L, 31L, 32L) + old.take(7)
        val incoming = incomingRaw.mapIndexed { index, raw -> sample(index, raw) }

        val plan = planHistoryMerge(
            incoming,
            existing,
            HistoryGenerationMeta(1, 10, 900_000L),
            deviceCount = 10,
            syncAtMillis = 2_000_000L,
        )

        assertFalse(plan.newGeneration)
        assertEquals(3, plan.samplesToInsert.size)
        assertEquals(3, plan.overlap?.newIndex)
    }
    @Test fun newE7AnchorDoesNotChangeStableIdentityAndCorrectsLateJoin() {
        val raw = (100L..109L).toList()
        val existing = raw.mapIndexed { i, value -> stored(i, value, newestAt = 3_000_000L) }
        val incoming = (listOf(500L, 501L, 502L) + raw).mapIndexed { i, value -> sample(i, value) }
        val plan = planHistoryMerge(incoming, existing, HistoryGenerationMeta(1, 10, 3_000_000L),
            deviceCount = 13, syncAtMillis = 3_300_000L, estimatedAnchorMillis = 3_240_000L)
        assertFalse(plan.newGeneration)
        assertEquals(3_360_000L, plan.anchorMillis)
        assertEquals(3_240_000L, plan.estimatedAnchorMillis)
        assertEquals(2_880_000L, plan.timeCorrections[existing.first().slotKeyMillis])
        assertEquals(listOf(3_360_000L, 3_240_000L, 3_120_000L), plan.samplesToInsert.map { it.second })
        val corrected = existing.map { it.copy(timeMillis = plan.timeCorrections[it.slotKeyMillis] ?: it.timeMillis) }
        val replay = incoming.mapIndexed { i, s ->
            if (i < 3) stored(i, s.rawValue, newestAt = plan.anchorMillis)
                .copy(timeMillis = plan.estimatedAnchorMillis - i * HISTORY_SLOT_MILLIS)
            else corrected[i - 3]
        }
        val repeated = planHistoryMerge(incoming, replay, HistoryGenerationMeta(1, 13, 3_300_000L),
            deviceCount = 13, syncAtMillis = 3_500_000L, estimatedAnchorMillis = 3_480_000L)
        assertFalse(repeated.newGeneration)
        assertTrue(repeated.samplesToInsert.isEmpty())
        assertTrue(repeated.timeCorrections.isEmpty())
    }

    @Test fun mismatchingCountHintCanUseUniqueCompleteRawOverlap() {
        val raw = (100L..109L).toList()
        val existing = raw.mapIndexed { i, value -> stored(i, value) }
        val incoming = (listOf(500L, 501L) + raw).mapIndexed { i, value -> sample(i, value) }
        val plan = planHistoryMerge(incoming, existing, HistoryGenerationMeta(1, 10, 1_000_000L),
            deviceCount = 13, syncAtMillis = 1_400_000L)
        assertFalse(plan.newGeneration)
        assertEquals(2, plan.samplesToInsert.size)
        val unverified = planHistoryMerge(incoming, existing, HistoryGenerationMeta(1, 10, 1_000_000L),
            deviceCount = null, syncAtMillis = 1_400_000L)
        assertFalse(unverified.newGeneration)
        assertEquals(2, unverified.samplesToInsert.size)
    }


    @Test fun downloadOnlyTheNewPrefixWithAComparisonWindow() {
        val old = HistoryGenerationMeta(1, 12000, 1_000L)
        assertEquals(35, historyDownloadCount(12003, old, 361_000L))
        assertEquals(32, historyDownloadCount(12000, old, 1_100L))
        assertEquals(12003, historyDownloadCount(12003, null, 361_000L))
        assertEquals(12003, historyDownloadCount(12003, old.copy(lastDeviceCount = null), 361_000L))
        assertEquals(1000, historyDownloadCount(1000, old, 361_000L))
        assertEquals(12000, historyDownloadCount(12000, old, 600_000L))
        assertEquals(25200, historyDownloadCount(25200, old, 361_000L))
    }

    @Test fun verifyAllOldWordsAndSlotPositionsBeforeCommittingAPrefix() {
        val meta = HistoryGenerationMeta(1, 12000, 1_000L)
        val old = List(50) { stored(it, 100L + it) }
        val fresh = List(35) { sample(it, 97L + it) }
        assertTrue(verifiedHistoryPrefix(fresh, old, meta, 12003, 35))
        val plan = planHistoryMerge(fresh, old, meta, 12003, 2_000_000L)
        assertEquals(3, plan.samplesToInsert.size)
        assertFalse(plan.newGeneration)
        assertFalse(verifiedHistoryPrefix(fresh.dropLast(1), old, meta, 12003, 35))
        assertFalse(verifiedHistoryPrefix(fresh.dropLast(1) + sample(34, 1L), old, meta, 12003, 35))
        assertFalse(verifiedHistoryPrefix(fresh, old.drop(1), meta, 12003, 35))
        assertFalse(verifiedHistoryPrefix(fresh, old, meta, 12004, 35))
        assertFalse(verifiedHistoryPrefix(fresh, old.take(31), meta, 12003, 35))
        assertFalse(verifiedHistoryPrefix(fresh, old, null, 12003, 35))
    }
}
