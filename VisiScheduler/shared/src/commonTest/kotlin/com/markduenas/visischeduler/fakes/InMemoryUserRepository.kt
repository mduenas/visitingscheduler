package com.markduenas.visischeduler.fakes

import com.markduenas.visischeduler.domain.entities.NotificationPreferences
import com.markduenas.visischeduler.domain.entities.Role
import com.markduenas.visischeduler.domain.entities.User
import com.markduenas.visischeduler.domain.repository.UserRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf

/**
 * In-memory [UserRepository] that only models the signed-in user.
 * Set [signedIn] to change who [currentUser] emits, or [currentUserError]
 * to make collecting [currentUser] fail.
 */
class InMemoryUserRepository(initialUser: User? = null) : UserRepository {

    private val current = MutableStateFlow(initialUser)

    var signedIn: User?
        get() = current.value
        set(value) {
            current.value = value
        }

    /** When set, collecting [currentUser] throws this instead of emitting. */
    var currentUserError: Throwable? = null

    override val currentUser: Flow<User?> = flow {
        currentUserError?.let { throw it }
        emitAll(current)
    }

    override suspend fun getUserById(userId: String): Result<User> =
        current.value?.takeIf { it.id == userId }?.let { Result.success(it) }
            ?: Result.failure(NoSuchElementException(userId))

    override suspend fun getUserByEmail(email: String): Result<User> = notNeeded()
    override fun getAllUsers(): Flow<List<User>> = flowOf(listOfNotNull(current.value))
    override fun getUsersByRole(role: Role): Flow<List<User>> = flowOf(emptyList())
    override fun getPendingVisitors(): Flow<List<User>> = flowOf(emptyList())
    override suspend fun searchUsers(query: String): Result<List<User>> = Result.success(emptyList())
    override suspend fun updateProfile(
        firstName: String?,
        lastName: String?,
        phoneNumber: String?,
        profileImageUrl: String?
    ): Result<User> = notNeeded()
    override suspend fun updateNotificationPreferences(preferences: NotificationPreferences): Result<User> = notNeeded()
    override suspend fun changePassword(currentPassword: String, newPassword: String): Result<Unit> = notNeeded()
    override suspend fun updateUserRole(userId: String, newRole: Role): Result<User> = notNeeded()
    override suspend fun approveVisitor(userId: String): Result<User> = notNeeded()
    override suspend fun denyVisitor(userId: String, reason: String): Result<Unit> = notNeeded()
    override suspend fun deactivateUser(userId: String): Result<User> = notNeeded()
    override suspend fun reactivateUser(userId: String): Result<User> = notNeeded()
    override suspend fun associateBeneficiary(beneficiaryId: String): Result<User> = notNeeded()
    override suspend fun removeBeneficiaryAssociation(beneficiaryId: String): Result<User> = notNeeded()
    override suspend fun uploadProfileImage(imageData: ByteArray): Result<String> = notNeeded()
    override suspend fun deleteAccount(): Result<Unit> = notNeeded()
    override suspend fun syncUser(): Result<User> = notNeeded()
    override suspend fun enableMfa(email: String): Result<Unit> = notNeeded()
    override suspend fun disableMfa(): Result<Unit> = notNeeded()

    private fun <T> notNeeded(): Result<T> =
        Result.failure(UnsupportedOperationException("not needed in tests"))
}
