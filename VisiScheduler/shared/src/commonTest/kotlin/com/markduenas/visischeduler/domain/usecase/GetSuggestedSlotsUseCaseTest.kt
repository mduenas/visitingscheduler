package com.markduenas.visischeduler.domain.usecase

import com.markduenas.visischeduler.domain.entities.TimeConstraints
import com.markduenas.visischeduler.domain.entities.TimeSlot
import com.markduenas.visischeduler.fakes.InMemoryRestrictionRepository
import com.markduenas.visischeduler.fakes.InMemoryTimeSlotRepository
import com.markduenas.visischeduler.fakes.InMemoryVisitRepository
import com.markduenas.visischeduler.testutil.TestFixtures
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock

/**
 * Tests the ranking used for suggested slots. The use case always looks at today's
 * slots, so fixtures are dated today.
 *
 * Score = availability% x 50 + max(0, 10 - |startHour - 11|) x 2 + remainingCapacity x 5
 */
class GetSuggestedSlotsUseCaseTest {

    private lateinit var slotRepository: InMemoryTimeSlotRepository
    private lateinit var restrictionRepository: InMemoryRestrictionRepository
    private lateinit var useCase: GetSuggestedSlotsUseCase

    private val today: LocalDate = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date

    @BeforeTest
    fun setup() {
        slotRepository = InMemoryTimeSlotRepository()
        restrictionRepository = InMemoryRestrictionRepository()
        val visitRepository = InMemoryVisitRepository(myVisitorId = "visitor-1")
        val available = GetAvailableSlotsUseCase(
            slotRepository,
            EvaluateRulesUseCase(restrictionRepository, visitRepository)
        )
        useCase = GetSuggestedSlotsUseCase(available, visitRepository)
        TestFixtures.resetIdCounter()
    }

    @Test
    fun `no open slots gives no suggestions`() = runTest {
        slotRepository.add(slot("full", hour = 11, booked = 4))

        assertTrue(useCase("beneficiary-1", "visitor-1").first().isEmpty())
    }

    @Test
    fun `slots are ranked by score and cut to the limit`() = runTest {
        slotRepository.add(
            slot("late-morning", hour = 11, booked = 0), // 50 + 20 + 20 = 90
            slot("early", hour = 8, booked = 0), // 50 + 14 + 20 = 84
            slot("half-booked", hour = 11, booked = 2), // 25 + 20 + 10 = 55
            slot("evening", hour = 20, booked = 0), // 50 + 2 + 20 = 72
            slot("night", hour = 22, booked = 0) // 50 + 0 + 20 = 70
        )

        val ids = useCase("beneficiary-1", "visitor-1", limit = 3).first().map { it.id }

        assertEquals(listOf("late-morning", "early", "evening"), ids)
    }

    @Test
    fun `default limit is three`() = runTest {
        slotRepository.add(
            slot("a", hour = 9),
            slot("b", hour = 10),
            slot("c", hour = 11),
            slot("d", hour = 12)
        )

        assertEquals(3, useCase("beneficiary-1", "visitor-1").first().size)
    }

    @Test
    fun `slots that break the visitor's rules are never suggested`() = runTest {
        restrictionRepository.add(
            TestFixtures.createRestriction(
                effectiveFrom = LocalDate(2020, 1, 1),
                timeConstraints = TimeConstraints(earliestStartTime = LocalTime(9, 0))
            )
        )
        slotRepository.add(slot("early", hour = 8), slot("later", hour = 14))

        val ids = useCase("beneficiary-1", "visitor-1").first().map { it.id }

        assertEquals(listOf("later"), ids)
    }

    private fun slot(id: String, hour: Int, capacity: Int = 4, booked: Int = 0): TimeSlot =
        TestFixtures.createTimeSlot(
            id = id,
            date = today,
            startTime = LocalTime(hour, 0),
            endTime = LocalTime(hour + 1, 0),
            maxCapacity = capacity,
            currentBookings = booked
        )
}
