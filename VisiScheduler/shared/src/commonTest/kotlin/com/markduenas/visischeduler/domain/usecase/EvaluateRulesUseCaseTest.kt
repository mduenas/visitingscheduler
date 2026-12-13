package com.markduenas.visischeduler.domain.usecase

import com.markduenas.visischeduler.domain.entities.BeneficiaryConstraints
import com.markduenas.visischeduler.domain.entities.Restriction
import com.markduenas.visischeduler.domain.entities.RestrictionScope
import com.markduenas.visischeduler.domain.entities.TimeConstraints
import com.markduenas.visischeduler.domain.entities.Visit
import com.markduenas.visischeduler.domain.entities.VisitStatus
import com.markduenas.visischeduler.domain.entities.VisitorConstraints
import com.markduenas.visischeduler.domain.repository.RestrictionViolation
import com.markduenas.visischeduler.domain.repository.ViolationType
import com.markduenas.visischeduler.fakes.InMemoryRestrictionRepository
import com.markduenas.visischeduler.fakes.InMemoryVisitRepository
import com.markduenas.visischeduler.testutil.TestFixtures
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Tests for the scheduling rule engine (time windows, recurring day rules, visitor
 * limits, capacity and rest periods) against in-memory repositories.
 */
class EvaluateRulesUseCaseTest {

    private lateinit var restrictionRepository: InMemoryRestrictionRepository
    private lateinit var visitRepository: InMemoryVisitRepository
    private lateinit var useCase: EvaluateRulesUseCase

    private val visitorId = "visitor-1"
    private val beneficiaryId = "beneficiary-1"
    private val visitDate = LocalDate(2030, 6, 12) // a Wednesday

    @BeforeTest
    fun setup() {
        restrictionRepository = InMemoryRestrictionRepository()
        visitRepository = InMemoryVisitRepository(myVisitorId = visitorId)
        useCase = EvaluateRulesUseCase(restrictionRepository, visitRepository)
        TestFixtures.resetIdCounter()
    }

    // ============================================================
    // APPLICABILITY
    // ============================================================

    @Test
    fun `no restrictions means no violations`() = runTest {
        assertTrue(evaluate().isEmpty())
    }

    @Test
    fun `inactive restriction is ignored`() = runTest {
        restrictionRepository.add(
            restriction(isActive = false, time = TimeConstraints(blockedDays = listOf(DayOfWeek.WEDNESDAY)))
        )

        assertTrue(evaluate().isEmpty())
    }

    @Test
    fun `restriction not yet effective is ignored`() = runTest {
        restrictionRepository.add(
            restriction(
                effectiveFrom = visitDate.plusDays(1),
                time = TimeConstraints(blockedDays = listOf(DayOfWeek.WEDNESDAY))
            )
        )

        assertTrue(evaluate().isEmpty())
    }

    @Test
    fun `expired restriction is ignored`() = runTest {
        restrictionRepository.add(
            restriction(
                effectiveUntil = visitDate.plusDays(-1),
                time = TimeConstraints(blockedDays = listOf(DayOfWeek.WEDNESDAY))
            )
        )

        assertTrue(evaluate().isEmpty())
    }

    @Test
    fun `restriction applies on its first and last effective day`() = runTest {
        restrictionRepository.add(
            restriction(
                effectiveFrom = visitDate,
                effectiveUntil = visitDate,
                time = TimeConstraints(blockedDays = listOf(DayOfWeek.WEDNESDAY))
            )
        )

        assertEquals(1, evaluate().size)
    }

    @Test
    fun `visitor specific restriction does not apply to unlisted visitor`() = runTest {
        restrictionRepository.add(
            restriction(
                scope = RestrictionScope.VISITOR_SPECIFIC,
                visitor = VisitorConstraints(blockedVisitorIds = listOf("someone-else"))
            )
        )

        assertTrue(evaluate().isEmpty())
    }

    // ============================================================
    // TIME CONSTRAINTS (recurring days, windows, duration, gaps)
    // ============================================================

    @Test
    fun `blocked weekday is a time violation`() = runTest {
        val rule = restriction(time = TimeConstraints(blockedDays = listOf(DayOfWeek.WEDNESDAY)))
        restrictionRepository.add(rule)

        val violation = evaluate().single()

        assertEquals(ViolationType.TIME_VIOLATION, violation.violationType)
        assertEquals(rule, violation.restriction)
    }

    @Test
    fun `blocked weekday rule recurs only on that weekday`() = runTest {
        restrictionRepository.add(
            restriction(time = TimeConstraints(blockedDays = listOf(DayOfWeek.WEDNESDAY)))
        )

        assertTrue(evaluate(date = visitDate.plusDays(1)).isEmpty()) // Thursday
        assertEquals(1, evaluate(date = visitDate.plusDays(7)).size) // next Wednesday
    }

    @Test
    fun `day outside allowed weekdays is a time violation`() = runTest {
        restrictionRepository.add(
            restriction(time = TimeConstraints(allowedDays = listOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)))
        )

        assertEquals(ViolationType.TIME_VIOLATION, evaluate().single().violationType)
    }

    @Test
    fun `day inside allowed weekdays passes`() = runTest {
        restrictionRepository.add(
            restriction(time = TimeConstraints(allowedDays = listOf(DayOfWeek.WEDNESDAY)))
        )

        assertTrue(evaluate().isEmpty())
    }

    @Test
    fun `start exactly at earliest start time passes and one minute earlier fails`() = runTest {
        restrictionRepository.add(restriction(time = TimeConstraints(earliestStartTime = LocalTime(9, 0))))

        assertTrue(evaluate(start = LocalTime(9, 0), end = LocalTime(10, 0)).isEmpty())
        assertEquals(
            ViolationType.TIME_VIOLATION,
            evaluate(start = LocalTime(8, 59), end = LocalTime(10, 0)).single().violationType
        )
    }

    @Test
    fun `end exactly at latest end time passes and one minute later fails`() = runTest {
        restrictionRepository.add(restriction(time = TimeConstraints(latestEndTime = LocalTime(17, 0))))

        assertTrue(evaluate(start = LocalTime(16, 0), end = LocalTime(17, 0)).isEmpty())
        assertEquals(1, evaluate(start = LocalTime(16, 0), end = LocalTime(17, 1)).size)
    }

    @Test
    fun `duration at the maximum passes and one minute over fails`() = runTest {
        restrictionRepository.add(restriction(time = TimeConstraints(maxDurationMinutes = 60)))

        assertTrue(evaluate(start = LocalTime(10, 0), end = LocalTime(11, 0)).isEmpty())
        assertEquals(1, evaluate(start = LocalTime(10, 0), end = LocalTime(11, 1)).size)
    }

    @Test
    fun `required gap after the day's last visit is enforced`() = runTest {
        restrictionRepository.add(restriction(time = TimeConstraints(requiredGapBetweenVisitsHours = 2)))
        visitRepository.add(visit("v1", LocalTime(9, 0), LocalTime(10, 0)))

        // 10:00 -> 11:59 is 1h59m, short of the 2h gap
        val violation = evaluate(start = LocalTime(11, 59), end = LocalTime(12, 59)).single()
        assertEquals(ViolationType.GAP_REQUIREMENT_VIOLATION, violation.violationType)

        // 10:00 -> 12:00 is exactly 2h
        assertTrue(evaluate(start = LocalTime(12, 0), end = LocalTime(13, 0)).isEmpty())
    }

    @Test
    fun `required gap ignores visits on other days`() = runTest {
        restrictionRepository.add(restriction(time = TimeConstraints(requiredGapBetweenVisitsHours = 2)))
        visitRepository.add(visit("v1", LocalTime(9, 0), LocalTime(10, 0), date = visitDate.plusDays(-1)))

        assertTrue(evaluate(start = LocalTime(10, 0), end = LocalTime(11, 0)).isEmpty())
    }

    @Test
    fun `one restriction reports only its first failing check`() = runTest {
        restrictionRepository.add(
            restriction(
                time = TimeConstraints(
                    blockedDays = listOf(DayOfWeek.WEDNESDAY),
                    earliestStartTime = LocalTime(12, 0)
                )
            )
        )

        val violation = evaluate(start = LocalTime(10, 0), end = LocalTime(11, 0)).single()

        assertTrue(violation.message.contains("blocked"), violation.message)
    }

    @Test
    fun `each failing restriction is reported`() = runTest {
        val dayRule = restriction(time = TimeConstraints(blockedDays = listOf(DayOfWeek.WEDNESDAY)))
        val durationRule = restriction(time = TimeConstraints(maxDurationMinutes = 30))
        restrictionRepository.add(dayRule, durationRule)

        val violations = evaluate(start = LocalTime(10, 0), end = LocalTime(11, 0))

        assertEquals(listOf(dayRule, durationRule), violations.map { it.restriction })
    }

    // ============================================================
    // VISITOR CONSTRAINTS
    // ============================================================

    @Test
    fun `blocked visitor is reported as visitor blocked`() = runTest {
        restrictionRepository.add(
            restriction(
                scope = RestrictionScope.VISITOR_SPECIFIC,
                visitor = VisitorConstraints(blockedVisitorIds = listOf(visitorId))
            )
        )

        assertEquals(ViolationType.VISITOR_BLOCKED, evaluate().single().violationType)
    }

    @Test
    fun `visitor missing from facility allow list is blocked`() = runTest {
        restrictionRepository.add(
            restriction(visitor = VisitorConstraints(allowedVisitorIds = listOf("approved-1")))
        )

        assertEquals(ViolationType.VISITOR_BLOCKED, evaluate().single().violationType)
    }

    @Test
    fun `visitor on allow list passes`() = runTest {
        restrictionRepository.add(
            restriction(visitor = VisitorConstraints(allowedVisitorIds = listOf("approved-1", visitorId)))
        )

        assertTrue(evaluate().isEmpty())
    }

    @Test
    fun `daily visit limit counts the visitor's own non-cancelled visits that day`() = runTest {
        restrictionRepository.add(restriction(visitor = VisitorConstraints(maxVisitsPerDay = 2)))
        visitRepository.add(
            visit("mine-1", LocalTime(8, 0), LocalTime(8, 30), visitor = visitorId),
            visit("mine-cancelled", LocalTime(9, 0), LocalTime(9, 30), visitor = visitorId, status = VisitStatus.CANCELLED),
            visit("mine-other-day", LocalTime(9, 0), LocalTime(9, 30), visitor = visitorId, date = visitDate.plusDays(1)),
            visit("someone-else", LocalTime(9, 0), LocalTime(9, 30), visitor = "visitor-2")
        )

        // Only "mine-1" counts: 1 < 2
        assertTrue(evaluate(start = LocalTime(14, 0), end = LocalTime(15, 0)).isEmpty())

        visitRepository.add(visit("mine-2", LocalTime(12, 0), LocalTime(12, 30), visitor = visitorId))

        // Now 2 visits that day: limit reached
        assertEquals(
            ViolationType.LIMIT_EXCEEDED,
            evaluate(start = LocalTime(14, 0), end = LocalTime(15, 0)).single().violationType
        )
    }

    @Test
    fun `guests are refused when visitor may not bring any`() = runTest {
        restrictionRepository.add(restriction(visitor = VisitorConstraints(canBringGuests = false)))

        assertTrue(evaluate(guests = 0).isEmpty())
        assertEquals(ViolationType.OTHER, evaluate(guests = 1).single().violationType)
    }

    @Test
    fun `guest count at the maximum passes and one more fails`() = runTest {
        restrictionRepository.add(restriction(visitor = VisitorConstraints(maxAdditionalGuests = 2)))

        assertTrue(evaluate(guests = 2).isEmpty())
        assertEquals(1, evaluate(guests = 3).size)
    }

    // ============================================================
    // BENEFICIARY CONSTRAINTS (capacity, overlaps, rest periods)
    // ============================================================

    @Test
    fun `capacity counts overlapping visitors including their guests`() = runTest {
        restrictionRepository.add(restriction(beneficiary = BeneficiaryConstraints(maxSimultaneousVisitors = 3)))
        // Existing 10:00-11:00 visit brings 1 guest: 2 people present
        visitRepository.add(visit("v1", LocalTime(10, 0), LocalTime(11, 0), guests = 1))

        // 2 present + 1 new visitor = 3: at capacity, allowed
        assertTrue(evaluate(start = LocalTime(10, 30), end = LocalTime(11, 30), guests = 0).isEmpty())

        // 2 present + 1 visitor + 1 guest = 4 > 3
        val violation = evaluate(start = LocalTime(10, 30), end = LocalTime(11, 30), guests = 1).single()
        assertEquals(ViolationType.CAPACITY_EXCEEDED, violation.violationType)
    }

    @Test
    fun `back to back visits do not overlap for capacity`() = runTest {
        restrictionRepository.add(restriction(beneficiary = BeneficiaryConstraints(maxSimultaneousVisitors = 1)))
        visitRepository.add(visit("v1", LocalTime(9, 0), LocalTime(10, 0)))

        assertTrue(evaluate(start = LocalTime(10, 0), end = LocalTime(11, 0)).isEmpty())
    }

    @Test
    fun `cancelled visits do not use capacity`() = runTest {
        restrictionRepository.add(restriction(beneficiary = BeneficiaryConstraints(maxSimultaneousVisitors = 1)))
        visitRepository.add(visit("v1", LocalTime(10, 0), LocalTime(11, 0), status = VisitStatus.CANCELLED))

        assertTrue(evaluate(start = LocalTime(10, 0), end = LocalTime(11, 0)).isEmpty())
    }

    @Test
    fun `visits for another beneficiary do not use capacity`() = runTest {
        restrictionRepository.add(restriction(beneficiary = BeneficiaryConstraints(maxSimultaneousVisitors = 1)))
        visitRepository.add(visit("v1", LocalTime(10, 0), LocalTime(11, 0), beneficiary = "beneficiary-2"))

        assertTrue(evaluate(start = LocalTime(10, 0), end = LocalTime(11, 0)).isEmpty())
    }

    @Test
    fun `new visit starting inside the rest period after another visit fails`() = runTest {
        restrictionRepository.add(restriction(beneficiary = BeneficiaryConstraints(restPeriodHours = 1)))
        visitRepository.add(visit("v1", LocalTime(10, 0), LocalTime(11, 0)))

        val violation = evaluate(start = LocalTime(11, 30), end = LocalTime(12, 30)).single()

        assertEquals(ViolationType.GAP_REQUIREMENT_VIOLATION, violation.violationType)
    }

    @Test
    fun `new visit ending inside the rest period before another visit fails`() = runTest {
        restrictionRepository.add(restriction(beneficiary = BeneficiaryConstraints(restPeriodHours = 1)))
        visitRepository.add(visit("v1", LocalTime(14, 0), LocalTime(15, 0)))

        assertEquals(1, evaluate(start = LocalTime(12, 0), end = LocalTime(13, 30)).size)
    }

    @Test
    fun `gap equal to the rest period passes`() = runTest {
        restrictionRepository.add(restriction(beneficiary = BeneficiaryConstraints(restPeriodHours = 1)))
        visitRepository.add(visit("v1", LocalTime(10, 0), LocalTime(11, 0)))

        assertTrue(evaluate(start = LocalTime(12, 0), end = LocalTime(13, 0)).isEmpty())
    }

    // ============================================================
    // ERRORS
    // ============================================================

    @Test
    fun `repository failure is returned as a failed result`() = runTest {
        visitRepository.failGetVisitsForBeneficiary = IllegalStateException("offline")

        val result = useCase(visitorId, beneficiaryId, visitDate, LocalTime(10, 0), LocalTime(11, 0))

        assertTrue(result.isFailure)
        assertEquals("offline", result.exceptionOrNull()?.message)
    }

    // ============================================================
    // HELPERS
    // ============================================================

    private suspend fun evaluate(
        start: LocalTime = LocalTime(10, 0),
        end: LocalTime = LocalTime(11, 0),
        guests: Int = 0,
        date: LocalDate = visitDate
    ): List<RestrictionViolation> =
        useCase(visitorId, beneficiaryId, date, start, end, guests).getOrThrow()

    private fun restriction(
        scope: RestrictionScope = RestrictionScope.FACILITY_WIDE,
        isActive: Boolean = true,
        effectiveFrom: LocalDate = LocalDate(2030, 1, 1),
        effectiveUntil: LocalDate? = null,
        time: TimeConstraints? = null,
        visitor: VisitorConstraints? = null,
        beneficiary: BeneficiaryConstraints? = null
    ): Restriction = TestFixtures.createRestriction(
        scope = scope,
        isActive = isActive,
        effectiveFrom = effectiveFrom,
        effectiveUntil = effectiveUntil,
        timeConstraints = time,
        visitorConstraints = visitor,
        beneficiaryConstraints = beneficiary
    )

    private fun visit(
        id: String,
        start: LocalTime,
        end: LocalTime,
        visitor: String = "visitor-2",
        beneficiary: String = beneficiaryId,
        status: VisitStatus = VisitStatus.APPROVED,
        guests: Int = 0,
        date: LocalDate = visitDate
    ): Visit = TestFixtures.createVisit(
        id = id,
        beneficiaryId = beneficiary,
        visitorId = visitor,
        scheduledDate = date,
        startTime = start,
        endTime = end,
        status = status,
        additionalVisitors = List(guests) { TestFixtures.createAdditionalVisitor() }
    )

    private fun LocalDate.plusDays(days: Int): LocalDate = plus(DatePeriod(days = days))
}
