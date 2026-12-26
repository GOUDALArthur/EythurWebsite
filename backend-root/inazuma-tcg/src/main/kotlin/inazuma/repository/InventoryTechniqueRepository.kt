package com.example.inazuma.repository

import com.example.inazuma.entity.InventoryTechniques
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.update
import java.time.LocalDateTime
import java.util.UUID

data class UserInventoryRecord(val cardId: Long, val quantities: InventoryQuantities)
data class InventoryQuantities(val obtained: Int, val held: Int)

class InventoryTechniqueRepository {

    fun findCard(userUuid: UUID, cardId: Long, forUpdate: Boolean = false): UserInventoryRecord? {
        val query = InventoryTechniques
            .selectAll()
            .where { (InventoryTechniques.userId eq userUuid) and (InventoryTechniques.card eq cardId) }
        if (forUpdate) query.forUpdate()
        return query.singleOrNull()
            ?.let {
                UserInventoryRecord(
                    cardId = it[InventoryTechniques.card].value,
                    quantities = InventoryQuantities(
                        obtained = it[InventoryTechniques.quantityObtained],
                        held = it[InventoryTechniques.quantityHeld]
                    )
                )
            }
    }

    fun insertCard(userUuid: UUID, cardId: Long, quantity: Int = 1) {
        InventoryTechniques.insert {
            it[userId] = userUuid
            it[this.card] = cardId
            it[quantityObtained] = quantity
            it[quantityHeld] = quantity
            it[obtainedAt] = LocalDateTime.now()
        }
    }

    fun updateCard(userUuid: UUID, cardId: Long, newQuantityObtained: Int, newQuantityHeld: Int) {
        InventoryTechniques.update({ (InventoryTechniques.userId eq userUuid) and (InventoryTechniques.card eq cardId) }) {
            it[quantityObtained] = newQuantityObtained
            it[quantityHeld] = newQuantityHeld
        }
    }

    fun getAllForUser(userUuid: UUID) : List<UserInventoryRecord> {
        return InventoryTechniques
            .selectAll()
            .where { InventoryTechniques.userId eq userUuid }
            .map {
                UserInventoryRecord(
                    cardId = it[InventoryTechniques.card].value,
                    quantities = InventoryQuantities(
                        obtained = it[InventoryTechniques.quantityObtained],
                        held = it[InventoryTechniques.quantityHeld]
                    )
                )
            }
    }

}
