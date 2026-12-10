package com.markduenas.visischeduler.fakes

import com.markduenas.visischeduler.domain.entities.BeneficiaryConstraints
import com.markduenas.visischeduler.domain.entities.Restriction
import com.markduenas.visischeduler.domain.entities.RestrictionScope
import com.markduenas.visischeduler.domain.entities.RestrictionType
import com.markduenas.visischeduler.domain.entities.TimeConstraints
import com.markduenas.visischeduler.domain.entities.VisitorConstraints
import com.markduenas.visischeduler.domain.repository.RestrictionRepository
import com.markduenas.visischeduler.domain.repository.RestrictionViolation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/**
 * In-memory [RestrictionRepository]. [getActiveRestrictions] returns every stored
 * restriction (active or not), so the rule engine's own isActive filter is exercised.
 */
class InMemoryRestrictionRepository : RestrictionRepository {

    private val restrictions = MutableStateFlow<List<Restriction>>(emptyList())

    fun add(vararg toAdd: Restriction) {
        restrictions.value = restrictions.value + toAdd
    }

    override fun getActiveRestrictions(): Flow<List<Restriction>> = restrictions

    override fun getRestrictionsByType(type: RestrictionType): Flow<List<Restriction>> =
        restrictions.map { list -> list.filter { it.type == type } }

    override fun getRestrictionsByScope(scope: RestrictionScope): Flow<List<Restriction>> =
        restrictions.map { list -> list.filter { it.scope == scope } }

    override suspend fun getRestrictionById(restrictionId: String): Result<Restriction> =
        restrictions.value.firstOrNull { it.id == restrictionId }?.let { Result.success(it) }
            ?: Result.failure(NoSuchElementException(restrictionId))

    override fun getRestrictionsForVisitor(visitorId: String): Flow<List<Restriction>> = restrictions

    override fun getRestrictionsForBeneficiary(beneficiaryId: String): Flow<List<Restriction>> = restrictions

    override fun getRestrictionsForVisitorBeneficiaryPair(
        visitorId: String,
        beneficiaryId: String
    ): Flow<List<Restriction>> = restrictions

    override fun getFacilityRestrictions(facilityId: String): Flow<List<Restriction>> =
        restrictions.map { list -> list.filter { it.facilityId == facilityId } }

    override suspend fun createRestriction(
        name: String,
        description: String,
        type: RestrictionType,
        scope: RestrictionScope,
        priority: Int,
        effectiveFrom: LocalDate,
        effectiveUntil: LocalDate?,
        timeConstraints: TimeConstraints?,
        visitorConstraints: VisitorConstraints?,
        beneficiaryConstraints: BeneficiaryConstraints?,
        facilityId: String?
    ): Result<Restriction> = Result.failure(UnsupportedOperationException("not needed in tests"))

    override suspend fun updateRestriction(restriction: Restriction): Result<Restriction> =
        Result.failure(UnsupportedOperationException("not needed in tests"))

    override suspend fun deactivateRestriction(restrictionId: String): Result<Restriction> =
        Result.failure(UnsupportedOperationException("not needed in tests"))

    override suspend fun reactivateRestriction(restrictionId: String): Result<Restriction> =
        Result.failure(UnsupportedOperationException("not needed in tests"))

    override suspend fun deleteRestriction(restrictionId: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("not needed in tests"))

    override suspend fun checkVisitRestrictions(
        visitorId: String,
        beneficiaryId: String,
        visitDate: LocalDate,
        startTime: LocalTime,
        endTime: LocalTime,
        additionalVisitorCount: Int
    ): Result<List<Restriction>> = Result.success(emptyList())

    override suspend fun getViolationExplanations(
        visitorId: String,
        beneficiaryId: String,
        visitDate: LocalDate,
        startTime: LocalTime,
        endTime: LocalTime,
        additionalVisitorCount: Int
    ): Result<List<RestrictionViolation>> = Result.success(emptyList())

    override suspend fun syncRestrictions(): Result<Unit> = Result.success(Unit)
}
