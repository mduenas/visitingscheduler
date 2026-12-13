package com.markduenas.visischeduler.fakes

import com.markduenas.visischeduler.domain.entities.AdditionalVisitor
import com.markduenas.visischeduler.domain.entities.Visit
import com.markduenas.visischeduler.domain.entities.VisitStatus
import com.markduenas.visischeduler.domain.entities.VisitType
import com.markduenas.visischeduler.domain.repository.VisitRepository
import com.markduenas.visischeduler.domain.repository.VisitStatistics
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.time.Instant

/**
 * In-memory [VisitRepository] backed by the production interface.
 *
 * [myVisitorId] decides which visits [getMyVisits] returns (the "signed-in" visitor).
 * Calls to [scheduleVisit], [approveVisit] and [denyVisit] are recorded so tests can
 * check what reached the data layer.
 */
class InMemoryVisitRepository(
    var myVisitorId: String = "visitor-1"
) : VisitRepository {

    private val visits = MutableStateFlow<Map<String, Visit>>(emptyMap())

    var scheduleResult: Result<Visit>? = null
    var failGetVisitsForBeneficiary: Throwable? = null

    val scheduleCalls = mutableListOf<ScheduleCall>()
    val approveCalls = mutableListOf<Pair<String, String?>>()
    val denyCalls = mutableListOf<Pair<String, String>>()

    data class ScheduleCall(
        val beneficiaryId: String,
        val scheduledDate: LocalDate,
        val startTime: LocalTime,
        val endTime: LocalTime,
        val visitType: VisitType,
        val purpose: String?,
        val notes: String?,
        val additionalVisitors: List<AdditionalVisitor>
    )

    fun add(vararg toAdd: Visit) {
        visits.value = visits.value + toAdd.associateBy { it.id }
    }

    override fun getMyVisits(): Flow<List<Visit>> =
        visits.map { all -> all.values.filter { it.visitorId == myVisitorId } }

    override fun getMyVisitsByStatus(status: VisitStatus): Flow<List<Visit>> =
        getMyVisits().map { list -> list.filter { it.status == status } }

    override fun getUpcomingVisits(): Flow<List<Visit>> =
        getMyVisits().map { list -> list.filter { it.isUpcoming } }

    override fun getPastVisits(): Flow<List<Visit>> =
        getMyVisits().map { list -> list.filter { it.isPast } }

    override suspend fun getVisitById(visitId: String): Result<Visit> =
        visits.value[visitId]?.let { Result.success(it) }
            ?: Result.failure(NoSuchElementException("Visit $visitId not found"))

    override fun getVisitsForBeneficiary(beneficiaryId: String): Flow<List<Visit>> {
        failGetVisitsForBeneficiary?.let { throw it }
        return visits.map { all -> all.values.filter { it.beneficiaryId == beneficiaryId } }
    }

    override fun getPendingApprovalVisits(): Flow<List<Visit>> =
        visits.map { all -> all.values.filter { it.status == VisitStatus.PENDING } }

    override fun getVisitsInDateRange(startDate: LocalDate, endDate: LocalDate): Flow<List<Visit>> =
        visits.map { all -> all.values.filter { it.scheduledDate in startDate..endDate } }

    override suspend fun scheduleVisit(
        beneficiaryId: String,
        scheduledDate: LocalDate,
        startTime: LocalTime,
        endTime: LocalTime,
        visitType: VisitType,
        purpose: String?,
        notes: String?,
        additionalVisitors: List<AdditionalVisitor>,
        videoCallLink: String?,
        videoCallPlatform: String?
    ): Result<Visit> {
        scheduleCalls += ScheduleCall(
            beneficiaryId, scheduledDate, startTime, endTime, visitType, purpose, notes, additionalVisitors
        )
        scheduleResult?.let { return it }
        val visit = Visit(
            id = "scheduled-${scheduleCalls.size}",
            beneficiaryId = beneficiaryId,
            visitorId = myVisitorId,
            scheduledDate = scheduledDate,
            startTime = startTime,
            endTime = endTime,
            visitType = visitType,
            purpose = purpose,
            notes = notes,
            additionalVisitors = additionalVisitors,
            videoCallLink = videoCallLink,
            videoCallPlatform = videoCallPlatform,
            createdAt = EPOCH,
            updatedAt = EPOCH
        )
        add(visit)
        return Result.success(visit)
    }

    override suspend fun updateVisit(visit: Visit): Result<Visit> {
        add(visit)
        return Result.success(visit)
    }

    override suspend fun cancelVisit(visitId: String, reason: String): Result<Visit> =
        changeStatus(visitId) { it.copy(status = VisitStatus.CANCELLED, cancellationReason = reason) }

    override suspend fun approveVisit(visitId: String, notes: String?): Result<Visit> {
        approveCalls += visitId to notes
        return changeStatus(visitId) { it.copy(status = VisitStatus.APPROVED) }
    }

    override suspend fun denyVisit(visitId: String, reason: String): Result<Visit> {
        denyCalls += visitId to reason
        return changeStatus(visitId) { it.copy(status = VisitStatus.DENIED, denialReason = reason) }
    }

    override suspend fun checkIn(visitId: String): Result<Visit> =
        changeStatus(visitId) { it.copy(status = VisitStatus.CHECKED_IN) }

    override suspend fun checkOut(visitId: String): Result<Visit> =
        changeStatus(visitId) { it.copy(status = VisitStatus.COMPLETED) }

    override suspend fun markAsNoShow(visitId: String): Result<Visit> =
        changeStatus(visitId) { it.copy(status = VisitStatus.NO_SHOW) }

    override suspend fun rescheduleVisit(
        visitId: String,
        newDate: LocalDate,
        newStartTime: LocalTime,
        newEndTime: LocalTime
    ): Result<Visit> = changeStatus(visitId) {
        it.copy(scheduledDate = newDate, startTime = newStartTime, endTime = newEndTime)
    }

    override suspend fun getVisitStatistics(): Result<VisitStatistics> {
        val mine = visits.value.values.filter { it.visitorId == myVisitorId }
        return Result.success(
            VisitStatistics(
                totalVisits = mine.size,
                completedVisits = mine.count { it.status == VisitStatus.COMPLETED },
                cancelledVisits = mine.count { it.status == VisitStatus.CANCELLED },
                noShowVisits = mine.count { it.status == VisitStatus.NO_SHOW },
                upcomingVisits = mine.count { it.isUpcoming },
                pendingVisits = mine.count { it.status == VisitStatus.PENDING }
            )
        )
    }

    override suspend fun syncVisits(): Result<Unit> = Result.success(Unit)

    private fun changeStatus(visitId: String, change: (Visit) -> Visit): Result<Visit> {
        val existing = visits.value[visitId]
            ?: return Result.failure(NoSuchElementException("Visit $visitId not found"))
        val updated = change(existing)
        add(updated)
        return Result.success(updated)
    }

    companion object {
        val EPOCH: Instant = Instant.fromEpochMilliseconds(0)
    }
}
