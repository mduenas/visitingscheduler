package com.markduenas.visischeduler.presentation.viewmodel

import com.markduenas.visischeduler.domain.entities.RestrictionScope
import com.markduenas.visischeduler.domain.entities.TimeSlot
import com.markduenas.visischeduler.domain.entities.VisitorConstraints
import com.markduenas.visischeduler.domain.usecase.EvaluateRulesUseCase
import com.markduenas.visischeduler.domain.usecase.GetAvailableSlotsUseCase
import com.markduenas.visischeduler.domain.usecase.GetSuggestedSlotsUseCase
import com.markduenas.visischeduler.domain.usecase.ScheduleVisitUseCase
import com.markduenas.visischeduler.fakes.InMemoryRestrictionRepository
import com.markduenas.visischeduler.fakes.InMemoryTimeSlotRepository
import com.markduenas.visischeduler.fakes.InMemoryUserRepository
import com.markduenas.visischeduler.fakes.InMemoryVisitRepository
import com.markduenas.visischeduler.presentation.state.UiEvent
import com.markduenas.visischeduler.presentation.viewmodel.scheduling.ScheduleVisitViewModel
import com.markduenas.visischeduler.presentation.viewmodel.scheduling.VisitDuration
import com.markduenas.visischeduler.testutil.TestFixtures
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.LocalDate
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalTime

/**
 * Tests [ScheduleVisitViewModel] with the real scheduling use cases wired to
 * in-memory repositories.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ScheduleVisitViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    private lateinit var slotRepository: InMemoryTimeSlotRepository
    private lateinit var restrictionRepository: InMemoryRestrictionRepository
    private lateinit var visitRepository: InMemoryVisitRepository
    private lateinit var userRepository: InMemoryUserRepository
    private lateinit var vm: ScheduleVisitViewModel

    private val visitDate = LocalDate(2030, 6, 12)
    private val visitorId = "visitor-1"

    @BeforeTest
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        TestFixtures.resetIdCounter()
        slotRepository = InMemoryTimeSlotRepository()
        restrictionRepository = InMemoryRestrictionRepository()
        visitRepository = InMemoryVisitRepository(myVisitorId = visitorId)
        userRepository = InMemoryUserRepository(TestFixtures.createApprovedVisitor(id = visitorId))

        val rules = EvaluateRulesUseCase(restrictionRepository, visitRepository)
        val available = GetAvailableSlotsUseCase(slotRepository, rules)
        vm = ScheduleVisitViewModel(
            scheduleVisitUseCase = ScheduleVisitUseCase(visitRepository, rules),
            getAvailableSlotsUseCase = available,
            getSuggestedSlotsUseCase = GetSuggestedSlotsUseCase(available, visitRepository),
            userRepository = userRepository
        )
    }

    @AfterTest
    fun teardown() {
        vm.onCleared()
        Dispatchers.resetMain()
    }

    @Test
    fun `new form cannot be submitted`() {
        val state = vm.uiState.value

        assertFalse(state.canSubmit)
        assertNull(state.selectedEndTime)
    }

    @Test
    fun `choosing a date loads that date's open slots`() = runTest {
        slotRepository.add(slot("open", 10), slot("full", 11, booked = 3))

        vm.setBeneficiary("beneficiary-1", "Grandma")
        vm.selectDate(visitDate)
        advanceUntilIdle()

        val state = vm.uiState.value
        assertFalse(state.isLoadingSlots)
        assertEquals(listOf("open"), state.availableSlots.map { it.id })
    }

    @Test
    fun `choosing a new date clears the chosen slot`() = runTest {
        val open = slot("open", 10)
        slotRepository.add(open)
        vm.setBeneficiary("beneficiary-1", "Grandma")
        vm.selectDate(visitDate)
        vm.selectTimeSlot(open)

        vm.selectDate(LocalDate(2030, 6, 13))
        advanceUntilIdle()

        val state = vm.uiState.value
        assertNull(state.selectedTimeSlot)
        assertNull(state.selectedStartTime)
        assertTrue(state.availableSlots.isEmpty())
    }

    @Test
    fun `choosing a slot sets the start time and end time from the duration`() {
        vm.selectTimeSlot(slot("open", 10))
        vm.setDuration(VisitDuration.ONE_AND_HALF_HOURS)

        val state = vm.uiState.value
        assertEquals(LocalTime(10, 0), state.selectedStartTime)
        assertEquals(LocalTime(11, 30), state.selectedEndTime) // 10:00 + 90 min
        assertFalse(state.isSlotSelectionExpanded)
    }

    @Test
    fun `submitting an empty form lists every missing field`() = runTest {
        vm.submitVisitRequest()
        advanceUntilIdle()

        val errors = vm.uiState.value.validationErrors
        assertEquals(setOf("beneficiary", "timeSlot", "startTime"), errors.keys)
        assertTrue(visitRepository.scheduleCalls.isEmpty())
    }

    @Test
    fun `visit running past the slot end is rejected`() = runTest {
        val open = slot("open", 10) // 10:00-11:00
        slotRepository.add(open)
        vm.setBeneficiary("beneficiary-1", "Grandma")
        vm.selectDate(visitDate)
        vm.selectTimeSlot(open)
        vm.setDuration(VisitDuration.TWO_HOURS)

        vm.submitVisitRequest()
        advanceUntilIdle()

        assertEquals(setOf("duration"), vm.uiState.value.validationErrors.keys)
        assertTrue(visitRepository.scheduleCalls.isEmpty())
    }

    @Test
    fun `valid submission schedules the visit and opens its details`() = runTest {
        val open = slot("open", 10)
        slotRepository.add(open)
        vm.setBeneficiary("beneficiary-1", "Grandma")
        vm.selectDate(visitDate)
        vm.selectTimeSlot(open)
        vm.setDuration(VisitDuration.THIRTY_MINUTES)
        vm.setReason("   ")
        vm.setNotes("Bring photos")

        vm.submitVisitRequest()
        advanceUntilIdle()

        val call = visitRepository.scheduleCalls.single()
        assertEquals("beneficiary-1", call.beneficiaryId)
        assertEquals(visitDate, call.scheduledDate)
        assertEquals(LocalTime(10, 0), call.startTime)
        assertEquals(LocalTime(10, 30), call.endTime)
        assertNull(call.purpose) // blank reason is not sent
        assertEquals("Bring photos", call.notes)
        assertFalse(vm.uiState.value.isSubmitting)

        val events = vm.events.take(2).toList()
        assertEquals(UiEvent.Navigate("visitDetails/scheduled-1"), events.last())
    }

    @Test
    fun `failed submission shows the error and stops submitting`() = runTest {
        visitRepository.scheduleResult = Result.failure(IllegalStateException("write failed"))
        val open = slot("open", 10)
        slotRepository.add(open)
        vm.setBeneficiary("beneficiary-1", "Grandma")
        vm.selectDate(visitDate)
        vm.selectTimeSlot(open)

        vm.submitVisitRequest()
        advanceUntilIdle()

        val state = vm.uiState.value
        assertFalse(state.isSubmitting)
        assertEquals("write failed", state.error?.message)
    }

    @Test
    fun `visitor blocked by a rule cannot schedule`() = runTest {
        restrictionRepository.add(
            TestFixtures.createRestriction(
                scope = RestrictionScope.VISITOR_SPECIFIC,
                effectiveFrom = LocalDate(2020, 1, 1),
                visitorConstraints = VisitorConstraints(blockedVisitorIds = listOf(visitorId))
            )
        )
        val open = slot("open", 10)
        slotRepository.add(open)
        vm.setBeneficiary("beneficiary-1", "Grandma")
        vm.selectDate(visitDate)
        vm.selectTimeSlot(open)

        vm.submitVisitRequest()
        advanceUntilIdle()

        assertNotNull(vm.uiState.value.error)
        assertTrue(visitRepository.scheduleCalls.isEmpty())
    }

    @Test
    fun `signed out user cannot schedule`() = runTest {
        val open = slot("open", 10)
        slotRepository.add(open)
        vm.setBeneficiary("beneficiary-1", "Grandma")
        vm.selectDate(visitDate)
        vm.selectTimeSlot(open)
        userRepository.signedIn = null

        vm.submitVisitRequest()
        advanceUntilIdle()

        val state = vm.uiState.value
        assertNotNull(state.error)
        assertFalse(state.isSubmitting)
        assertTrue(visitRepository.scheduleCalls.isEmpty())
    }

    @Test
    fun `failing to load the signed-in user shows the error and stops submitting`() = runTest {
        val open = slot("open", 10)
        slotRepository.add(open)
        vm.setBeneficiary("beneficiary-1", "Grandma")
        vm.selectDate(visitDate)
        vm.selectTimeSlot(open)
        userRepository.currentUserError = IllegalStateException("permission denied")

        vm.submitVisitRequest()
        advanceUntilIdle()

        val state = vm.uiState.value
        assertFalse(state.isSubmitting)
        assertEquals("permission denied", state.error?.message)
        assertTrue(visitRepository.scheduleCalls.isEmpty())
    }

    @Test
    fun `no more than five guests can be added`() {
        repeat(6) { vm.incrementGuestCount() }

        assertEquals(5, vm.uiState.value.additionalVisitors.size)
    }

    @Test
    fun `removing a guest drops the last one added`() {
        repeat(3) { vm.incrementGuestCount() }

        vm.decrementGuestCount()

        assertEquals(listOf("1", "2"), vm.uiState.value.additionalVisitors.map { it.id })
    }

    @Test
    fun `removing a guest from an empty list does nothing`() {
        vm.decrementGuestCount()

        assertTrue(vm.uiState.value.additionalVisitors.isEmpty())
    }

    @Test
    fun `reset keeps the beneficiary and clears the rest`() = runTest {
        vm.setBeneficiary("beneficiary-1", "Grandma")
        vm.setReason("Birthday")
        vm.incrementGuestCount()

        vm.resetForm()
        advanceUntilIdle()

        val state = vm.uiState.value
        assertEquals("beneficiary-1", state.beneficiaryId)
        assertEquals("Grandma", state.beneficiaryName)
        assertEquals("", state.reason)
        assertTrue(state.additionalVisitors.isEmpty())
    }

    private fun slot(id: String, hour: Int, capacity: Int = 3, booked: Int = 0): TimeSlot =
        TestFixtures.createTimeSlot(
            id = id,
            date = visitDate,
            startTime = LocalTime(hour, 0),
            endTime = LocalTime(hour + 1, 0),
            maxCapacity = capacity,
            currentBookings = booked
        )
}
