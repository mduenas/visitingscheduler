package com.markduenas.visischeduler.fakes

import com.markduenas.visischeduler.domain.entities.CheckIn
import com.markduenas.visischeduler.domain.entities.CheckInMethod
import com.markduenas.visischeduler.domain.entities.ExpectedVisitor
import com.markduenas.visischeduler.domain.entities.QrCodeData
import com.markduenas.visischeduler.domain.entities.QrValidationResult
import com.markduenas.visischeduler.domain.entities.VisitorBadge
import com.markduenas.visischeduler.domain.repository.CheckInRepository
import com.markduenas.visischeduler.domain.repository.CheckInStatistics
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.datetime.LocalDate
import kotlin.time.Instant

/**
 * In-memory [CheckInRepository] covering check-in and check-out only.
 */
class InMemoryCheckInRepository : CheckInRepository {

    private val checkIns = mutableMapOf<String, CheckIn>()

    val checkInCalls = mutableListOf<Pair<String, CheckInMethod>>()
    var checkOutCalls = 0
        private set

    fun add(checkIn: CheckIn) {
        checkIns[checkIn.id] = checkIn
    }

    override suspend fun checkIn(visitId: String, method: CheckInMethod): Result<CheckIn> {
        checkInCalls += visitId to method
        val record = CheckIn(
            id = "checkin-${checkInCalls.size}",
            visitId = visitId,
            checkInTime = FIXED_TIME,
            checkOutTime = null,
            method = method,
            notes = null,
            rating = null
        )
        add(record)
        return Result.success(record)
    }

    override suspend fun checkOut(
        checkInId: String,
        notes: String?,
        rating: Int?,
        moodLevel: Int?,
        energyLevel: Int?
    ): Result<CheckIn> {
        checkOutCalls++
        val existing = checkIns[checkInId]
            ?: return Result.failure(NoSuchElementException(checkInId))
        val updated = existing.copy(
            checkOutTime = FIXED_TIME,
            notes = notes,
            rating = rating,
            moodLevel = moodLevel,
            energyLevel = energyLevel
        )
        add(updated)
        return Result.success(updated)
    }

    override suspend fun getCheckInById(checkInId: String): Result<CheckIn> =
        checkIns[checkInId]?.let { Result.success(it) }
            ?: Result.failure(NoSuchElementException(checkInId))

    override fun getActiveCheckIn(visitId: String): Flow<CheckIn?> =
        flowOf(checkIns.values.firstOrNull { it.visitId == visitId && it.isActive })

    override fun getCheckInsForVisit(visitId: String): Flow<List<CheckIn>> =
        flowOf(checkIns.values.filter { it.visitId == visitId })

    override suspend fun generateQrCode(visitId: String): Result<QrCodeData> = notNeeded()
    override suspend fun validateQrCode(qrData: String): Result<QrValidationResult> = notNeeded()
    override fun getTodayExpectedVisitors(): Flow<List<ExpectedVisitor>> = flowOf(emptyList())
    override fun getExpectedVisitorsForDate(date: LocalDate): Flow<List<ExpectedVisitor>> = flowOf(emptyList())
    override suspend fun generateVisitorBadge(checkInId: String): Result<VisitorBadge> = notNeeded()
    override suspend fun verifyBadge(badgeQrData: String): Result<VisitorBadge> = notNeeded()
    override suspend fun getCheckInStatistics(startDate: LocalDate, endDate: LocalDate): Result<CheckInStatistics> =
        notNeeded()
    override suspend fun syncCheckIns(): Result<Unit> = Result.success(Unit)

    private fun <T> notNeeded(): Result<T> =
        Result.failure(UnsupportedOperationException("not needed in tests"))

    companion object {
        val FIXED_TIME: Instant = Instant.fromEpochMilliseconds(1_000_000)
    }
}
