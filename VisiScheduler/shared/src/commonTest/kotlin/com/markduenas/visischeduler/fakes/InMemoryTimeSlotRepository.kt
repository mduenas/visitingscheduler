package com.markduenas.visischeduler.fakes

import com.markduenas.visischeduler.domain.entities.TimeSlot
import com.markduenas.visischeduler.domain.repository.TimeSlotRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.datetime.LocalDate

/**
 * In-memory [TimeSlotRepository]. Like the Firestore source it returns every slot it
 * holds for a date, full or not, so callers' own filtering can be checked.
 * Slots are not keyed by beneficiary; the beneficiary id is ignored.
 */
class InMemoryTimeSlotRepository : TimeSlotRepository {

    private val slots = MutableStateFlow<List<TimeSlot>>(emptyList())

    fun add(vararg toAdd: TimeSlot) {
        slots.value = slots.value + toAdd
    }

    override fun getAvailableSlotsForDate(beneficiaryId: String, date: LocalDate): Flow<List<TimeSlot>> =
        slots.map { list -> list.filter { it.date == date } }

    override fun getAvailableSlotsForDateRange(
        beneficiaryId: String,
        startDate: LocalDate,
        endDate: LocalDate
    ): Flow<List<TimeSlot>> = slots.map { list -> list.filter { it.date in startDate..endDate } }

    override suspend fun getSlotById(slotId: String): Result<TimeSlot> =
        slots.value.firstOrNull { it.id == slotId }?.let { Result.success(it) }
            ?: Result.failure(NoSuchElementException("Slot $slotId not found"))

    override suspend fun getNextAvailableSlot(beneficiaryId: String): Result<TimeSlot?> =
        Result.success(slots.value.filter { it.isAvailable && !it.isFull }.minByOrNull { it.date })

    override suspend fun reserveSlot(slotId: String): Result<TimeSlot> =
        Result.failure(UnsupportedOperationException("not needed in tests"))

    override suspend fun releaseSlot(slotId: String): Result<TimeSlot> =
        Result.failure(UnsupportedOperationException("not needed in tests"))

    override suspend fun syncSlots(): Result<Unit> = Result.success(Unit)
}
