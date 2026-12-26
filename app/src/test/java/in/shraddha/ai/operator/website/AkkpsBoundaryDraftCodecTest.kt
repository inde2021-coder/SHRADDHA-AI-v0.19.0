package `in`.shraddha.ai.operator.website

import org.junit.Assert.*
import org.junit.Test

class AkkpsBoundaryDraftCodecTest {
    private val points = listOf(
        AkkpsGeoPoint(23.0, 78.0),
        AkkpsGeoPoint(23.0001, 78.0001)
    )

    @Test fun unfinishedDraftRoundTripPreservesPointsAndAccuracy() {
        val timestamp = System.currentTimeMillis()
        val restored = AkkpsBoundaryDraftCodec.decode(AkkpsBoundaryDraftCodec.encode(points, 4.5f, timestamp))
        assertEquals(points, restored.points)
        assertEquals(4.5f, restored.bestAccuracyMeters!!, 0.001f)
        assertEquals(timestamp, restored.updatedAtEpochMillis)
    }

    @Test fun acceptsDraftWithOnePointAndUnknownAccuracy() {
        val restored = AkkpsBoundaryDraftCodec.decode(
            AkkpsBoundaryDraftCodec.encode(points.take(1), null, System.currentTimeMillis())
        )
        assertEquals(1, restored.points.size)
        assertNull(restored.bestAccuracyMeters)
    }

    @Test fun rejectsOutOfRangeCoordinatesAndDuplicateAdjacentPoints() {
        assertTrue(runCatching { AkkpsBoundaryDraftCodec.encode(listOf(AkkpsGeoPoint(91.0, 78.0)), null, System.currentTimeMillis()) }.isFailure)
        assertTrue(runCatching { AkkpsBoundaryDraftCodec.encode(listOf(AkkpsGeoPoint(23.0, 181.0)), null, System.currentTimeMillis()) }.isFailure)
        assertTrue(runCatching { AkkpsBoundaryDraftCodec.encode(listOf(points[0], points[0]), null, System.currentTimeMillis()) }.isFailure)
    }

    @Test fun rejectsInvalidAccuracyTimestampAndOversizedPayload() {
        assertTrue(runCatching { AkkpsBoundaryDraftCodec.encode(points, 1_001f, System.currentTimeMillis()) }.isFailure)
        assertTrue(runCatching { AkkpsBoundaryDraftCodec.encode(points, null, 0L) }.isFailure)
        assertTrue(runCatching { AkkpsBoundaryDraftCodec.decode("x".repeat(200_001)) }.isFailure)
    }

    @Test fun rejectsFutureTimestampAndMalformedOrUnsupportedDrafts() {
        assertTrue(runCatching { AkkpsBoundaryDraftCodec.encode(points, null, System.currentTimeMillis() + 120_000L) }.isFailure)
        assertTrue(runCatching { AkkpsBoundaryDraftCodec.decode("{not-json") }.isFailure)
        assertTrue(runCatching {
            AkkpsBoundaryDraftCodec.decode("""{"version":99,"updatedAt":1,"points":[{"lat":23.0,"lon":78.0}]}""")
        }.isFailure)
    }

    @Test fun rejectsDraftsThatExceedMaximumPointCount() {
        val tooManyPoints = (0..AkkpsBoundaryGeometry.MAX_POINTS).map { index ->
            AkkpsGeoPoint(10.0 + index * 0.00001, 70.0 + index * 0.00001)
        }
        assertTrue(runCatching {
            AkkpsBoundaryDraftCodec.encode(tooManyPoints, null, System.currentTimeMillis())
        }.isFailure)
    }
}
