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
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Tests the real [GetAvailableSlotsUseCase]: capacity filtering, per-visitor rule
 * filtering, grouping by date and the availability check. Complements
 * GetAvailableSlotsUseCaseTest, which covers the slot fixtures.
 */
class GetAvailableSlotsUseCaseFilteringTest {

    private lateinit var slotRepository: InMemoryTimeSlotRepository
    private lateinit var restrictionRepository: InMemoryRestrictionRepository
    private lateinit var visitRepository: InMemoryVisitRepository
    private lateinit var useCase: GetAvailableSlotsUseCase

    private val beneficiaryId = "beneficiary-1"
    private val date = LocalDate(2030, 6, 12)

    @BeforeTest
    fun setup() {
        slotRepository = InMemoryTimeSlotRepository()
        restrictionRepository = InMemoryRestrictionRepository()
        visitRepository = InMemoryVisitRepository(myVisitorId = "visitor-1")
        useCase = GetAvailableSlotsUseCase(
            slotRepository,
            EvaluateRulesUseCase(restrictionRepository, visitRepository)
        )
        TestFixtures.resetIdCounter()
    }

    @Test
    fun `unavailable full and overbooked slots are excluded`() = runTest {
        slotRepository.add(
            slot("open", hour = 9, capacity = 3, booked = 0),
            slot("partly-booked", hour = 10, capacity = 3, booked = 2),
            slot("full", hour = 11, capacity = 3, booked = 3),
            slot("overbooked", hour = 12, capacity = 3, booked = 4),
            slot("closed", hour = 13, capacity = 3, booked = 0, available = false)
        )

        val ids = useCase(beneficiaryId, date).first().map { it.id }

        assertEquals(listOf("open", "partly-booked"), ids)
    }

    @Test
    fun `slots on other dates are not returned`() = runTest {
        slotRepository.add(slot("today", hour = 9), slot("tomorrow", hour = 9, date = LocalDate(2030, 6, 13)))

        assertEquals(listOf("today"), useCase(beneficiaryId, date).first().map { it.id })
    }

    @Test
    fun `with a visitor slots that break that visitor's rules are hidden`() = runTest {
        restrictionRepository.add(
            TestFixtures.createRestriction(
                effectiveFrom = LocalDate(2030, 1, 1),
                timeConstraints = TimeConstraints(latestEndTime = LocalTime(12, 0))
            )
        )
        slotRepository.add(slot("morning", hour = 10), slot("noon", hour = 12))

        val withVisitor = useCase(beneficiaryId, date, visitorId = "visitor-1").first().map { it.id }
        val withoutVisitor = useCase(beneficiaryId, date).first().map { it.id }

        assertEquals(listOf("morning"), withVisitor)
        assertEquals(listOf("morning", "noon"), withoutVisitor)
    }

    @Test
    fun `slots stay visible when the rule check itself fails`() = runTest {
        visitRepository.failGetVisitsForBeneficiary = IllegalStateException("offline")
        slotRepository.add(slot("morning", hour = 10))

        val ids = useCase(beneficiaryId, date, visitorId = "visitor-1").first().map { it.id }

        assertEquals(listOf("morning"), ids)
    }

    @Test
    fun `date range groups open slots by date`() = runTest {
        val day2 = LocalDate(2030, 6, 13)
        val outside = LocalDate(2030, 6, 20)
        slotRepository.add(
            slot("d1-a", hour = 9),
            slot("d1-full", hour = 10, capacity = 1, booked = 1),
            slot("d2-a", hour = 9, date = day2),
            slot("d2-b", hour = 10, date = day2),
            slot("outside", hour = 9, date = outside)
        )

        val grouped = useCase.getForDateRange(beneficiaryId, date, day2).first()

        assertEquals(setOf(date, day2), grouped.keys)
        assertEquals(listOf("d1-a"), grouped.getValue(date).map { it.id })
        assertEquals(listOf("d2-a", "d2-b"), grouped.getValue(day2).map { it.id })
    }

    @Test
    fun `date range with only full slots is empty`() = runTest {
        slotRepository.add(slot("full", hour = 9, capacity = 2, booked = 2))

        assertTrue(useCase.getForDateRange(beneficiaryId, date, date).first().isEmpty())
    }

    @Test
    fun `availability check reports remaining capacity for an open slot`() = runTest {
        slotRepository.add(slot("s1", hour = 9, capacity = 4, booked = 1))

        val availability = useCase.checkSlotAvailability("s1").getOrThrow()

        assertTrue(availability.isAvailable)
        assertEquals(3, availability.remainingCapacity)
        assertNull(availability.reason)
    }

    @Test
    fun `availability check explains a fully booked slot`() = runTest {
        slotRepository.add(slot("s1", hour = 9, capacity = 2, booked = 2))

        val availability = useCase.checkSlotAvailability("s1").getOrThrow()

        assertFalse(availability.isAvailable)
        assertEquals(0, availability.remainingCapacity)
        assertEquals("Slot is fully booked", availability.reason)
    }

    @Test
    fun `availability check prefers the closed reason over the full reason`() = runTest {
        slotRepository.add(slot("s1", hour = 9, capacity = 2, booked = 2, available = false))

        val availability = useCase.checkSlotAvailability("s1").getOrThrow()

        assertFalse(availability.isAvailable)
        assertEquals("Slot is not available", availability.reason)
    }

    @Test
    fun `availability check for an unknown slot fails`() = runTest {
        assertTrue(useCase.checkSlotAvailability("missing").isFailure)
    }

    @Test
    fun `high availability slots meet the threshold inclusively and are sorted best first`() = runTest {
        slotRepository.add(
            slot("half", hour = 9, capacity = 4, booked = 2), // 50%
            slot("quarter", hour = 10, capacity = 4, booked = 3), // 25%
            slot("empty", hour = 11, capacity = 4, booked = 0), // 100%
            slot("closed", hour = 12, capacity = 4, booked = 0, available = false)
        )

        val ids = useCase.getHighAvailabilitySlots(beneficiaryId, date, minAvailabilityPercent = 0.5f)
            .first().map { it.id }

        assertEquals(listOf("empty", "half"), ids)
    }

    private fun slot(
        id: String,
        hour: Int,
        capacity: Int = 3,
        booked: Int = 0,
        available: Boolean = true,
        date: LocalDate = this.date
    ): TimeSlot = TestFixtures.createTimeSlot(
        id = id,
        date = date,
        startTime = LocalTime(hour, 0),
        endTime = LocalTime(hour + 1, 0),
        maxCapacity = capacity,
        currentBookings = booked,
        isAvailable = available
    )
}
