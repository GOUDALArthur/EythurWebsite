package com.example.inazuma.repository

import com.example.inazuma.entity.InventoryTechniques
import com.example.inazuma.entity.TechniqueCard
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import java.time.LocalDateTime
import java.util.UUID
import kotlin.collections.forEach

class InventoryTechniqueRepository {

    fun saveCards(userUuid: UUID, cards: List<TechniqueCard>) = transaction {
        cards.forEach { card ->
            // Vérification si l'utilisateur possède déjà la technique
            val existing = InventoryTechniques
                .selectAll()
                .where { (InventoryTechniques.userId eq userUuid) and (InventoryTechniques.card eq card.id.value) }
                .singleOrNull()

            if (existing != null) {
                // Incrémentation de la quantité si déjà possédée
                val currentQty = existing[InventoryTechniques.quantity]
                InventoryTechniques.update({ (InventoryTechniques.userId eq userUuid) and (InventoryTechniques.card eq card.id.value) }) {
                    it[quantity] = currentQty + 1
                }
            } else {
                // Sinon insertion
                InventoryTechniques.insert {
                    it[userId] = userUuid
                    it[this.card] = card.id.value
                    it[quantity] = 1
                    it[obtainedAt] = LocalDateTime.now()
                }
            }
        }
    }
}