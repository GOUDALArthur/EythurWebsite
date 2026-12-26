package com.example.auth.service

import com.example.auth.database.AuthDatabaseFactory
import com.example.auth.entity.Role
import com.example.auth.entity.Roles
import com.example.auth.entity.Profile
import com.example.auth.entity.Profiles
import org.jetbrains.exposed.sql.select
import org.jetbrains.exposed.sql.SizedCollection
import org.jetbrains.exposed.sql.transactions.transaction
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.UUID

@Serializable
data class UserProfileDTO(
    val id: String,
    val email: String?,
    val username: String?,
    val roles: List<String>
)

class UserService {

    fun usernames(ids: Set<UUID>): Map<UUID, String> = transaction(AuthDatabaseFactory.db) {
        Profiles.select(Profiles.id, Profiles.username).where { Profiles.id inList ids }
            .mapNotNull { row ->
                row[Profiles.username]?.takeIf { it.isNotBlank() }?.let { row[Profiles.id].value to it }
            }.toMap()
    }

    fun getUserById(supabaseId: String): UserProfileDTO? {
        val uuid = UUID.fromString(supabaseId)
        return transaction(AuthDatabaseFactory.db) {
            val profile = Profile.findById(uuid) ?: return@transaction null
            UserProfileDTO(
                id = profile.id.value.toString(),
                email = profile.email,
                username = profile.username,
                roles = profile.roles.map { it.name }
            )
        }
    }

    fun getOrCreateUser(supabaseId: String, userEmail: String, userName: String): Profile {
        val uuid = UUID.fromString(supabaseId)
        return transaction(AuthDatabaseFactory.db) {

            val existingUser = Profile.findById(uuid)
            if (existingUser != null) {
                return@transaction existingUser
            }

            val newUser = Profile.new(uuid) {
                email = userEmail
                username = userName
            }

            val defaultRole = Role.find { Roles.name eq "USER" }.firstOrNull()
                ?: Role.new { name = "USER" }
            newUser.roles = SizedCollection(listOf(defaultRole))

            newUser
        }
    }

    fun updateUsername(supabaseId: String, newUsername: String): Profile? {
        val uuid = UUID.fromString(supabaseId)
        return transaction(AuthDatabaseFactory.db) {
            val profile = Profile.findById(uuid)
            profile?.username = newUsername
            profile
        }
    }
}