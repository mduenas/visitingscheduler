package com.markduenas.visischeduler.domain.usecase

import com.markduenas.visischeduler.domain.entities.AdditionalVisitor
import com.markduenas.visischeduler.domain.entities.TimeConstraints
import com.markduenas.visischeduler.domain.entities.VisitType
import com.markduenas.visischeduler.domain.entities.VisitorConstraints
import com.markduenas.visischeduler.domain.repository.ViolationType
import com.markduenas.visischeduler.fakes.InMemoryRestrictionRepository
import com.markduenas.visischeduler.fakes.InMemoryVisitRepository
import com.markduenas.visischeduler.testutil.TestFixtures
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Tests the real [ScheduleVisitUseCase]: request validation, rule-engine wiring and
 * hand-off to the repository. Complements ScheduleVisitUseCaseTest, which covers the
 * test fakes' conflict helpers.
 */
class ScheduleVisitUseCaseValidationTest {

    private lateinit var restrictionRepository: InMemoryRestrictionRepository
    private lateinit var visitRepository: InMemoryVisitRepository
    private lateinit var useCase: ScheduleVisitUseCase

    private val futureDate = LocalDate(2030, 6, 12) // a Wednesday, safely in the future

    @BeforeTest
    fun setup() {
        restrictionRepository = InMemoryRestrictionRepository()
        visitRepository = InMemoryVisitRepository(myVisitorId = "visitor-1")
        useCase = ScheduleVisitUseCase(
            visitRepository,
            EvaluateRulesUseCase(restrictionRepository, visitRepository)
        )
        TestFixtures.resetIdCounter()
    }

    @Test
    fun `valid request is passed to the repository unchanged`() = runTest {
        val guest = TestFixtures.createAdditionalVisitor(id = "g1")

        val result = useCase(
            request(
                visitType = VisitType.VIDEO_CALL,
                purpose = "Birthday",
                notes = "Bring cake",
                additionalVisitors = listOf(guest)
            )
        )

        assertTrue(result.isSuccess)
        val call = visitRepository.scheduleCalls.single()
        assertEquals("beneficiary-1", call.beneficiaryId)
        assertEquals(futureDate, call.scheduledDate)
        assertEquals(LocalTime(10, 0), call.startTime)
        assertEquals(LocalTime(11, 0), call.endTime)
        assertEquals(VisitType.VIDEO_CALL, call.visitType)
        assertEquals("Birthday", call.purpose)
        assertEquals("Bring cake", call.notes)
        assertEquals(listOf(guest), call.additionalVisitors)
    }

    @Test
    fun `date in the past is rejected`() = runTest {
        val result = useCase(request(date = LocalDate(2020, 1, 1)))

        assertIs<ScheduleVisitException.InvalidDate>(result.exceptionOrNull())
        assertTrue(visitRepository.scheduleCalls.isEmpty())
    }

    @Test
    fun `end time equal to start time is rejected`() = runTest {
        val result = useCase(request(start = LocalTime(10, 0), end = LocalTime(10, 0)))

        assertIs<ScheduleVisitException.InvalidTime>(result.exceptionOrNull())
    }

    @Test
    fun `end time before start time is rejected`() = runTest {
        val result = useCase(request(start = LocalTime(11, 0), end = LocalTime(10, 0)))

        assertIs<ScheduleVisitException.InvalidTime>(result.exceptionOrNull())
    }

    @Test
    fun `visit shorter than 30 minutes is rejected`() = runTest {
        val result = useCase(request(start = LocalTime(10, 0), end = LocalTime(10, 29)))

        assertIs<ScheduleVisitException.InvalidDuration>(result.exceptionOrNull())
    }

    @Test
    fun `visit of exactly 30 minutes is accepted`() = runTest {
        val result = useCase(request(start = LocalTime(10, 0), end = LocalTime(10, 30)))

        assertTrue(result.isSuccess)
    }

    @Test
    fun `visit of exactly 4 hours is accepted`() = runTest {
        val result = useCase(request(start = LocalTime(10, 0), end = LocalTime(14, 0)))

        assertTrue(result.isSuccess)
    }

    @Test
    fun `visit longer than 4 hours is rejected`() = runTest {
        val result = useCase(request(start = LocalTime(10, 0), end = LocalTime(14, 1)))

        assertIs<ScheduleVisitException.InvalidDuration>(result.exceptionOrNull())
    }

    @Test
    fun `five additional visitors are accepted`() = runTest {
        val result = useCase(request(additionalVisitors = guests(5)))

        assertTrue(result.isSuccess)
    }

    @Test
    fun `six additional visitors are rejected`() = runTest {
        val result = useCase(request(additionalVisitors = guests(6)))

        assertIs<ScheduleVisitException.TooManyVisitors>(result.exceptionOrNull())
        assertTrue(visitRepository.scheduleCalls.isEmpty())
    }

    @Test
    fun `rule violations stop the visit and are returned with details`() = runTest {
        restrictionRepository.add(
            TestFixtures.createRestriction(
                effectiveFrom = LocalDate(2030, 1, 1),
                timeConstraints = TimeConstraints(blockedDays = listOf(DayOfWeek.WEDNESDAY))
            )
        )

        val error = useCase(request()).exceptionOrNull()

        assertIs<ScheduleVisitException.DetailedRestrictionViolation>(error)
        assertEquals(ViolationType.TIME_VIOLATION, error.violations.single().violationType)
        assertTrue(visitRepository.scheduleCalls.isEmpty())
    }

    @Test
    fun `guest count is checked against the rules`() = runTest {
        restrictionRepository.add(
            TestFixtures.createRestriction(
                effectiveFrom = LocalDate(2030, 1, 1),
                visitorConstraints = VisitorConstraints(maxAdditionalGuests = 1)
            )
        )

        assertTrue(useCase(request(additionalVisitors = guests(1))).isSuccess)
        assertIs<ScheduleVisitException.DetailedRestrictionViolation>(
            useCase(request(additionalVisitors = guests(2))).exceptionOrNull()
        )
    }

    @Test
    fun `rule engine failure is reported as a restriction check failure`() = runTest {
        visitRepository.failGetVisitsForBeneficiary = IllegalStateException("offline")

        val error = useCase(request()).exceptionOrNull()

        assertIs<ScheduleVisitException.RestrictionCheckFailed>(error)
        assertTrue(error.message!!.contains("offline"))
        assertTrue(visitRepository.scheduleCalls.isEmpty())
    }

    @Test
    fun `repository failure is returned to the caller`() = runTest {
        visitRepository.scheduleResult = Result.failure(IllegalStateException("write failed"))

        val result = useCase(request())

        assertEquals("write failed", result.exceptionOrNull()?.message)
    }

    private fun request(
        date: LocalDate = futureDate,
        start: LocalTime = LocalTime(10, 0),
        end: LocalTime = LocalTime(11, 0),
        visitType: VisitType = VisitType.IN_PERSON,
        purpose: String? = null,
        notes: String? = null,
        additionalVisitors: List<AdditionalVisitor> = emptyList()
    ) = ScheduleVisitRequest(
        visitorId = "visitor-1",
        beneficiaryId = "beneficiary-1",
        scheduledDate = date,
        startTime = start,
        endTime = end,
        visitType = visitType,
        purpose = purpose,
        notes = notes,
        additionalVisitors = additionalVisitors
    )

    private fun guests(count: Int) = List(count) { TestFixtures.createAdditionalVisitor() }
}
