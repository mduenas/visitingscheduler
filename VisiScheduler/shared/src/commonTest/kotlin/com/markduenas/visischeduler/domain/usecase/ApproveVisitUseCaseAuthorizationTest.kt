package com.markduenas.visischeduler.domain.usecase

import com.markduenas.visischeduler.domain.entities.VisitStatus
import com.markduenas.visischeduler.fakes.InMemoryUserRepository
import com.markduenas.visischeduler.fakes.InMemoryVisitRepository
import com.markduenas.visischeduler.testutil.TestFixtures
import kotlinx.coroutines.test.runTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Tests the real [ApproveVisitUseCase]: who may approve or deny, which visits can be
 * decided, and denial-reason validation. Complements ApproveVisitUseCaseTest, which
 * covers the test fakes.
 */
class ApproveVisitUseCaseAuthorizationTest {

    private lateinit var visitRepository: InMemoryVisitRepository
    private lateinit var userRepository: InMemoryUserRepository
    private lateinit var useCase: ApproveVisitUseCase

    private val validReason = "Conflicts with therapy"

    @BeforeTest
    fun setup() {
        TestFixtures.resetIdCounter()
        visitRepository = InMemoryVisitRepository()
        userRepository = InMemoryUserRepository(TestFixtures.createPrimaryCoordinator())
        useCase = ApproveVisitUseCase(visitRepository, userRepository)
        visitRepository.add(TestFixtures.createVisit(id = "pending", status = VisitStatus.PENDING))
    }

    // ============================================================
    // APPROVE
    // ============================================================

    @Test
    fun `coordinator approves a pending visit`() = runTest {
        val result = useCase.approve("pending", notes = "See you then")

        assertEquals(VisitStatus.APPROVED, result.getOrThrow().status)
        assertEquals(listOf<Pair<String, String?>>("pending" to "See you then"), visitRepository.approveCalls)
    }

    @Test
    fun `admin may approve`() = runTest {
        userRepository.signedIn = TestFixtures.createAdmin()

        assertTrue(useCase.approve("pending").isSuccess)
    }

    @Test
    fun `signed out user cannot approve`() = runTest {
        userRepository.signedIn = null

        assertIs<ApproveVisitException.NotAuthenticated>(useCase.approve("pending").exceptionOrNull())
        assertTrue(visitRepository.approveCalls.isEmpty())
    }

    @Test
    fun `visitor cannot approve`() = runTest {
        userRepository.signedIn = TestFixtures.createApprovedVisitor()

        assertIs<ApproveVisitException.NotAuthorized>(useCase.approve("pending").exceptionOrNull())
    }

    @Test
    fun `unknown visit cannot be approved`() = runTest {
        assertIs<ApproveVisitException.VisitNotFound>(useCase.approve("missing").exceptionOrNull())
    }

    @Test
    fun `only pending visits can be approved`() = runTest {
        visitRepository.add(TestFixtures.createVisit(id = "approved", status = VisitStatus.APPROVED))
        visitRepository.add(TestFixtures.createVisit(id = "cancelled", status = VisitStatus.CANCELLED))

        assertIs<ApproveVisitException.InvalidStatus>(useCase.approve("approved").exceptionOrNull())
        assertIs<ApproveVisitException.InvalidStatus>(useCase.approve("cancelled").exceptionOrNull())
        assertTrue(visitRepository.approveCalls.isEmpty())
    }

    @Test
    fun `secondary coordinator may approve a visit with up to two guests`() = runTest {
        userRepository.signedIn = TestFixtures.createSecondaryCoordinator()
        visitRepository.add(
            TestFixtures.createVisit(id = "two-guests", additionalVisitors = guests(2))
        )

        assertTrue(useCase.approve("two-guests").isSuccess)
    }

    @Test
    fun `secondary coordinator may not approve a visit with three guests`() = runTest {
        userRepository.signedIn = TestFixtures.createSecondaryCoordinator()
        visitRepository.add(
            TestFixtures.createVisit(id = "three-guests", additionalVisitors = guests(3))
        )

        assertIs<ApproveVisitException.NotAuthorized>(useCase.approve("three-guests").exceptionOrNull())
    }

    @Test
    fun `primary coordinator may approve a visit with three guests`() = runTest {
        visitRepository.add(
            TestFixtures.createVisit(id = "three-guests", additionalVisitors = guests(3))
        )

        assertTrue(useCase.approve("three-guests").isSuccess)
    }

    // ============================================================
    // DENY
    // ============================================================

    @Test
    fun `coordinator denies a pending visit with a reason`() = runTest {
        val result = useCase.deny("pending", validReason)

        assertEquals(VisitStatus.DENIED, result.getOrThrow().status)
        assertEquals(listOf("pending" to validReason), visitRepository.denyCalls)
    }

    @Test
    fun `blank denial reason is rejected`() = runTest {
        assertIs<ApproveVisitException.InvalidReason>(useCase.deny("pending", "   ").exceptionOrNull())
    }

    @Test
    fun `denial reason needs at least ten characters`() = runTest {
        assertIs<ApproveVisitException.InvalidReason>(useCase.deny("pending", "Too short").exceptionOrNull())
        assertTrue(useCase.deny("pending", "Ten chars!").isSuccess)
    }

    @Test
    fun `reason is checked before the user`() = runTest {
        userRepository.signedIn = null

        assertIs<ApproveVisitException.InvalidReason>(useCase.deny("pending", "").exceptionOrNull())
    }

    @Test
    fun `visitor cannot deny`() = runTest {
        userRepository.signedIn = TestFixtures.createApprovedVisitor()

        assertIs<ApproveVisitException.NotAuthorized>(useCase.deny("pending", validReason).exceptionOrNull())
        assertTrue(visitRepository.denyCalls.isEmpty())
    }

    @Test
    fun `only pending visits can be denied`() = runTest {
        visitRepository.add(TestFixtures.createVisit(id = "approved", status = VisitStatus.APPROVED))

        assertIs<ApproveVisitException.InvalidStatus>(useCase.deny("approved", validReason).exceptionOrNull())
    }

    // ============================================================
    // BULK
    // ============================================================

    @Test
    fun `bulk approve returns a result for each visit`() = runTest {
        visitRepository.add(TestFixtures.createVisit(id = "pending-2", status = VisitStatus.PENDING))

        val results = useCase.bulkApprove(listOf("pending", "pending-2", "missing"))

        assertEquals(setOf("pending", "pending-2", "missing"), results.keys)
        assertTrue(results.getValue("pending").isSuccess)
        assertTrue(results.getValue("pending-2").isSuccess)
        assertIs<ApproveVisitException.VisitNotFound>(results.getValue("missing").exceptionOrNull())
    }

    @Test
    fun `bulk deny with a short reason fails every visit`() = runTest {
        val results = useCase.bulkDeny(listOf("pending"), reason = "no")

        assertIs<ApproveVisitException.InvalidReason>(results.getValue("pending").exceptionOrNull())
        assertTrue(visitRepository.denyCalls.isEmpty())
    }

    private fun guests(count: Int) = List(count) { TestFixtures.createAdditionalVisitor() }
}
