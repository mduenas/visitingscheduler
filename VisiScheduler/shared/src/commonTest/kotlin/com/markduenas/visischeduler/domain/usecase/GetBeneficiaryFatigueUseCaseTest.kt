package com.markduenas.visischeduler.domain.usecase

import com.markduenas.visischeduler.domain.entities.VisitStatus
import com.markduenas.visischeduler.fakes.InMemoryVisitRepository
import com.markduenas.visischeduler.testutil.TestFixtures
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours

/**
 * Tests the 7- and 30-day fatigue windows and level thresholds. The use case reads the
 * system clock and time zone, so visits are placed well inside or outside each window.
 */
class GetBeneficiaryFatigueUseCaseTest {

    private lateinit var visitRepository: InMemoryVisitRepository
    private lateinit var useCase: GetBeneficiaryFatigueUseCase

    private val beneficiaryId = "beneficiary-1"
    private var nextId = 0

    @BeforeTest
    fun setup() {
        TestFixtures.resetIdCounter()
        visitRepository = InMemoryVisitRepository()
        useCase = GetBeneficiaryFatigueUseCase(visitRepository)
    }

    @Test
    fun `no visits is normal`() = runTest {
        val assessment = useCase(beneficiaryId)

        assertEquals(FatigueLevel.NORMAL, assessment.level)
        assertEquals(0, assessment.visitsLast7Days)
        assertEquals(0, assessment.visitsLast30Days)
        assertEquals("0 visits in the last 7 days", assessment.summaryText)
    }

    @Test
    fun `level thresholds follow visits in the last seven days`() = runTest {
        val expected = listOf(
            2 to FatigueLevel.NORMAL,
            3 to FatigueLevel.ELEVATED,
            4 to FatigueLevel.ELEVATED,
            5 to FatigueLevel.HIGH,
            6 to FatigueLevel.HIGH,
            7 to FatigueLevel.CRITICAL,
            9 to FatigueLevel.CRITICAL
        )

        for ((count, level) in expected) {
            visitRepository = InMemoryVisitRepository()
            useCase = GetBeneficiaryFatigueUseCase(visitRepository)
            repeat(count) { addVisitAgo(1.days + it.hours) }

            assertEquals(level, useCase(beneficiaryId).level, "for $count visits")
        }
    }

    @Test
    fun `only completed and approved visits count`() = runTest {
        addVisitAgo(1.days, VisitStatus.COMPLETED)
        addVisitAgo(2.days, VisitStatus.APPROVED)
        addVisitAgo(3.days, VisitStatus.PENDING)
        addVisitAgo(3.days, VisitStatus.CANCELLED)
        addVisitAgo(4.days, VisitStatus.DENIED)
        addVisitAgo(4.days, VisitStatus.NO_SHOW)

        val assessment = useCase(beneficiaryId)

        assertEquals(2, assessment.visitsLast7Days)
        assertEquals(2, assessment.visitsLast30Days)
    }

    @Test
    fun `older visits count only in the thirty day window`() = runTest {
        addVisitAgo(2.days)
        addVisitAgo(10.days)
        addVisitAgo(25.days)
        addVisitAgo(40.days)

        val assessment = useCase(beneficiaryId)

        assertEquals(1, assessment.visitsLast7Days)
        assertEquals(3, assessment.visitsLast30Days)
    }

    @Test
    fun `visits for other beneficiaries are ignored`() = runTest {
        addVisitAgo(1.days, beneficiary = "beneficiary-2")

        assertEquals(0, useCase(beneficiaryId).visitsLast7Days)
    }

    @Test
    fun `summary uses singular for one visit`() = runTest {
        addVisitAgo(1.days)

        assertEquals("1 visit in the last 7 days", useCase(beneficiaryId).summaryText)
    }

    @Test
    fun `only normal is not a warning`() {
        assertFalse(FatigueLevel.NORMAL.isWarning)
        assertTrue(FatigueLevel.ELEVATED.isWarning)
        assertTrue(FatigueLevel.HIGH.isWarning)
        assertTrue(FatigueLevel.CRITICAL.isWarning)
    }

    private fun addVisitAgo(
        ago: Duration,
        status: VisitStatus = VisitStatus.COMPLETED,
        beneficiary: String = beneficiaryId
    ) {
        val start = (Clock.System.now() - ago).toLocalDateTime(TimeZone.currentSystemDefault())
        visitRepository.add(
            TestFixtures.createVisit(
                id = "visit-${nextId++}",
                beneficiaryId = beneficiary,
                scheduledDate = start.date,
                startTime = start.time,
                endTime = start.time,
                status = status
            )
        )
    }
}
