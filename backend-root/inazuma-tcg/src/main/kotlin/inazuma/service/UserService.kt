package com.example.inazuma.service

import com.example.inazuma.database.InazumaDatabaseFactory
import com.example.inazuma.dto.UserDataDTO
import com.example.inazuma.dto.UserProfileInitializationDTO
import com.example.inazuma.repository.UserRepository
import org.jetbrains.exposed.sql.transactions.TransactionManager
import org.jetbrains.exposed.sql.transactions.transaction
import java.sql.Connection
import java.sql.SQLException
import java.time.OffsetDateTime
import java.util.UUID

class UserService(
    private val userRepository: UserRepository,
    private val profileRules: InazumaProfileRules
) {

    fun findDataById(userUuid: UUID): UserDataDTO? = transaction(InazumaDatabaseFactory.db) {
        userRepository.findById(userUuid)?.let { UserDataDTO.fromEntity(it) }
    }

    /**
     * Atomically initializes `public.user_data` once for [userUuid] with the configured initial gold,
     * keeping existing rows untouched (never issues an UPDATE on `user_data`).
     *
     * Uses local `TRANSACTION_READ_COMMITTED` (without altering global Hikari `REPEATABLE_READ`)
     * plus bounded retry on serialization/deadlock conflicts so two concurrent initializations
     * on the same UUID both succeed and observe the single persisted row.
     */
    fun initializeProfile(userUuid: UUID): UserProfileInitializationDTO = initializeProfileInternal(userUuid, null)

    internal fun initializeProfileInternal(
        userUuid: UUID,
        afterInsertBeforeCommit: ((Boolean) -> Unit)?
    ): UserProfileInitializationDTO {
        val db = InazumaDatabaseFactory.db
        check(TransactionManager.managerFor(db)?.currentOrNull() == null) {
            "initializeProfile must own its top-level transaction"
        }
        val initialGold = profileRules.initialGold
        var lastError: Throwable? = null
        for (attempt in 1..3) {
            try {
                return transaction(
                    transactionIsolation = Connection.TRANSACTION_READ_COMMITTED,
                    readOnly = false,
                    db = db
                ) {
                    repetitionAttempts = 1
                    val jdbc = connection.connection as Connection
                    jdbc.createStatement().use { it.execute("SET LOCAL lock_timeout = '8s'") }

                    val created = jdbc.prepareStatement(
                        """INSERT INTO public.user_data (user_id, gold, token, badge, locked_gold)
                           VALUES (?, ?, 0, 0, 0)
                           ON CONFLICT (user_id) DO NOTHING
                           RETURNING user_id"""
                    ).use { st ->
                        st.setObject(1, userUuid)
                        st.setLong(2, initialGold)
                        st.executeQuery().use { rs -> rs.next() }
                    }

                    afterInsertBeforeCommit?.invoke(created)

                    jdbc.prepareStatement(
                        """SELECT user_id, gold, locked_gold, token, badge, created_at
                           FROM public.user_data
                           WHERE user_id = ?"""
                    ).use { st ->
                        st.setObject(1, userUuid)
                        st.executeQuery().use { rs ->
                            if (!rs.next()) {
                                throw IllegalStateException("Profile row not visible after atomic initialization")
                            }
                            val id = rs.getObject(1, UUID::class.java)
                            val gold = rs.getLong(2)
                            val lockedGold = rs.getLong(3)
                            val token = rs.getLong(4)
                            val badge = rs.getLong(5)
                            val createdAt = rs.getObject(6, OffsetDateTime::class.java)
                            UserProfileInitializationDTO(
                                userId = id.toString(),
                                lockedGold = lockedGold,
                                availableGold = Math.subtractExact(gold, lockedGold),
                                gold = gold,
                                token = token,
                                badge = badge,
                                createdAt = createdAt.toString(),
                                created = created
                            )
                        }
                    }
                }
            } catch (e: SQLException) {
                if (attempt < 3 && e.sqlState in setOf("40001", "40P01")) {
                    lastError = e
                    continue
                }
                throw e
            } catch (e: IllegalStateException) {
                if (attempt < 3 && e.message == "Profile row not visible after atomic initialization") {
                    lastError = e
                    continue
                }
                throw e
            }
        }
        throw checkNotNull(lastError)
    }
}
