package com.markduenas.visischeduler.domain.usecase

import com.markduenas.visischeduler.domain.entities.CheckIn
import com.markduenas.visischeduler.domain.entities.CheckInMethod
import com.markduenas.visischeduler.domain.entities.VisitStatus
import com.markduenas.visischeduler.fakes.InMemoryCheckInRepository
import com.markduenas.visischeduler.fakes.InMemoryVisitRepository
import com.markduenas.visischeduler.testutil.TestFixtures
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Tests [CheckInUseCase] and [CheckOutUseCase] validation.
 *
 * CheckInUseCase reads the system clock directly, so the too-early / too-late windows
 * are not covered here; the success case uses a visit spanning the whole of today.
 */
class CheckInOutUseCaseTest {

    private lateinit var visitRepository: InMemoryVisitRepository
    private lateinit var checkInRepository: InMemoryCheckInRepository
    private lateinit var checkIn: CheckInUseCase
    private lateinit var checkOut: CheckOutUseCase

    @BeforeTest
    fun setup() {
        TestFixtures.resetIdCounter()
        visitRepository = InMemoryVisitRepository()
        checkInRepository = InMemoryCheckInRepository()
        checkIn = CheckInUseCase(checkInRepository, visitRepository)
        checkOut = CheckOutUseCase(checkInRepository)
    }

    // ============================================================
    // CHECK IN
    // ============================================================

    @Test
    fun `check in to an unknown visit fails`() = runTest {
        assertIs<CheckInException.VisitNotFound>(checkIn(CheckInRequest("missing")).exceptionOrNull())
    }

    @Test
    fun `only approved visits can be checked in`() = runTest {
        visitRepository.add(TestFixtures.createVisit(id = "pending", status = VisitStatus.PENDING))

        assertIs<CheckInException.InvalidVisitStatus>(checkIn(CheckInRequest("pending")).exceptionOrNull())
        assertTrue(checkInRepository.checkInCalls.isEmpty())
    }

    @Test
    fun `visit on another day cannot be checked in`() = runTest {
        visitRepository.add(
            TestFixtures.createVisit(
                id = "future",
                status = VisitStatus.APPROVED,
                scheduledDate = LocalDate(2030, 6, 12)
            )
        )

        assertIs<CheckInException.InvalidTimeWindow>(checkIn(CheckInRequest("future")).exceptionOrNull())
        assertTrue(checkInRepository.checkInCalls.isEmpty())
    }

    @Test
    fun `approved visit today is checked in with the requested method`() = runTest {
        val today = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
        visitRepository.add(
            TestFixtures.createVisit(
                id = "today",
                status = VisitStatus.APPROVED,
                scheduledDate = today,
                startTime = LocalTime(0, 0),
                endTime = LocalTime(23, 59, 59, 999_999_999)
            )
        )

        val result = checkIn(CheckInRequest("today", CheckInMethod.QR_CODE))

        assertTrue(result.isSuccess)
        assertEquals(listOf("today" to CheckInMethod.QR_CODE), checkInRepository.checkInCalls)
    }

    // ============================================================
    // CHECK OUT
    // ============================================================

    @Test
    fun `rating outside one to five is rejected before any lookup`() = runTest {
        assertIs<CheckOutException.InvalidRating>(checkOut(CheckOutRequest("c1", rating = 0)).exceptionOrNull())
        assertIs<CheckOutException.InvalidRating>(checkOut(CheckOutRequest("c1", rating = 6)).exceptionOrNull())
        assertEquals(0, checkInRepository.checkOutCalls)
    }

    @Test
    fun `ratings at the bounds are accepted`() = runTest {
        checkInRepository.add(activeCheckIn("c1"))
        checkInRepository.add(activeCheckIn("c5"))

        assertTrue(checkOut(CheckOutRequest("c1", rating = 1)).isSuccess)
        assertTrue(checkOut(CheckOutRequest("c5", rating = 5)).isSuccess)
    }

    @Test
    fun `unknown check in cannot be checked out`() = runTest {
        assertIs<CheckOutException.CheckInNotFound>(checkOut(CheckOutRequest("missing")).exceptionOrNull())
    }

    @Test
    fun `already checked out visit cannot check out again`() = runTest {
        checkInRepository.add(activeCheckIn("c1").copy(checkOutTime = Instant.fromEpochMilliseconds(5_000)))

        assertIs<CheckOutException.AlreadyCheckedOut>(checkOut(CheckOutRequest("c1")).exceptionOrNull())
        assertEquals(0, checkInRepository.checkOutCalls)
    }

    @Test
    fun `notes of 500 characters are accepted and 501 are rejected`() = runTest {
        checkInRepository.add(activeCheckIn("c1"))

        assertIs<CheckOutException.NotesTooLong>(
            checkOut(CheckOutRequest("c1", notes = "a".repeat(501))).exceptionOrNull()
        )
        assertTrue(checkOut(CheckOutRequest("c1", notes = "a".repeat(500))).isSuccess)
    }

    @Test
    fun `check out passes notes rating mood and energy to the repository`() = runTest {
        checkInRepository.add(activeCheckIn("c1"))

        val result = checkOut(
            CheckOutRequest("c1", notes = "Good visit", rating = 4, moodLevel = 5, energyLevel = 2)
        ).getOrThrow()

        assertTrue(result.isCheckedOut)
        assertEquals("Good visit", result.notes)
        assertEquals(4, result.rating)
        assertEquals(5, result.moodLevel)
        assertEquals(2, result.energyLevel)
    }

    private fun activeCheckIn(id: String) = CheckIn(
        id = id,
        visitId = "visit-$id",
        checkInTime = Instant.fromEpochMilliseconds(1_000),
        checkOutTime = null,
        method = CheckInMethod.MANUAL,
        notes = null,
        rating = null
    )
}
