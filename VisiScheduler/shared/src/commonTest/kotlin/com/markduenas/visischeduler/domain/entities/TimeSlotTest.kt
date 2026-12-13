package com.markduenas.visischeduler.domain.entities

import com.markduenas.visischeduler.testutil.TestFixtures
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Tests the capacity properties of [TimeSlot].
 */
class TimeSlotTest {

    private val tolerance = 0.0001f

    @Test
    fun `remaining capacity is capacity minus bookings`() {
        val slot = TestFixtures.createTimeSlot(maxCapacity = 5, currentBookings = 2)

        assertEquals(3, slot.remainingCapacity)
        assertFalse(slot.isFull)
    }

    @Test
    fun `slot is full when bookings equal capacity`() {
        val slot = TestFixtures.createTimeSlot(maxCapacity = 3, currentBookings = 3)

        assertEquals(0, slot.remainingCapacity)
        assertTrue(slot.isFull)
    }

    @Test
    fun `overbooked slot counts as full`() {
        val slot = TestFixtures.createTimeSlot(maxCapacity = 3, currentBookings = 4)

        assertEquals(-1, slot.remainingCapacity)
        assertTrue(slot.isFull)
    }

    @Test
    fun `zero capacity slot is full with zero availability`() {
        val slot = TestFixtures.createTimeSlot(maxCapacity = 0, currentBookings = 0)

        assertTrue(slot.isFull)
        assertEquals(0f, slot.availabilityPercentage, tolerance)
    }

    @Test
    fun `availability percentage is remaining over capacity`() {
        // 1 of 4 booked: 3 / 4 = 0.75
        val slot = TestFixtures.createTimeSlot(maxCapacity = 4, currentBookings = 1)

        assertEquals(0.75f, slot.availabilityPercentage, tolerance)
    }

    @Test
    fun `availability percentage of an empty slot is one`() {
        val slot = TestFixtures.createTimeSlot(maxCapacity = 3, currentBookings = 0)

        assertEquals(1f, slot.availabilityPercentage, tolerance)
    }
}
