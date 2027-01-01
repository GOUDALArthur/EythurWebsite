package com.example.inazuma.service

import com.example.inazuma.database.InazumaDatabaseFactory
import com.example.inazuma.dto.DebugCollectionDTO
import com.example.inazuma.dto.DebugCollectionItemDTO
import org.jetbrains.exposed.sql.transactions.transaction
import java.sql.Connection
import java.sql.SQLException

object DebugCollections {
    private const val VERSION = "extract(epoch from coalesce(updated_at, created_at))::text"

    private enum class Section(val table: String, val items: (DebugCollectionDTO) -> List<DebugCollectionItemDTO>) {
        PLAYERS("collection_player_composition", DebugCollectionDTO::players),
        TECHNIQUES("collection_technique_composition", DebugCollectionDTO::techniques),
        PLAYER_REWARDS("collection_player_reward", DebugCollectionDTO::playerRewards),
        TECHNIQUE_REWARDS("collection_technique_reward", DebugCollectionDTO::techniqueRewards)
    }

    fun list(): List<DebugCollectionDTO> = transaction(InazumaDatabaseFactory.db) {
        val db = connection.connection as Connection
        val sections = Section.values().associateWith { section ->
            val rows = mutableMapOf<Long, MutableList<DebugCollectionItemDTO>>()
            val condition = if (section == Section.PLAYERS) "condition" else "NULL"
            db.createStatement().use { statement ->
                statement.executeQuery(
                    "SELECT id_collection, id_card, quantity, $condition FROM ${section.table} WHERE deleted_at IS NULL ORDER BY id_card"
                ).use { result ->
                    while (result.next()) {
                        rows.getOrPut(result.getLong(1)) { mutableListOf() }
                            .add(DebugCollectionItemDTO(result.getLong(2), result.getInt(3), result.getString(4)))
                    }
                }
            }
            rows
        }
        db.createStatement().use { statement ->
            statement.executeQuery("SELECT id, name, $VERSION FROM collection WHERE deleted_at IS NULL ORDER BY name, id").use { result ->
                buildList {
                    while (result.next()) {
                        val id = result.getLong(1)
                        fun items(section: Section) = sections.getValue(section)[id].orEmpty()
                        add(DebugCollectionDTO(result.getString(2), items(Section.PLAYERS), items(Section.TECHNIQUES),
                            items(Section.PLAYER_REWARDS), items(Section.TECHNIQUE_REWARDS), id, result.getString(3)))
                    }
                }
            }
        }
    }

    fun save(id: Long?, input: DebugCollectionDTO): DebugCollectionDTO {
        if (input.name.isBlank() || input.id != id || (id != null && input.version == null)) {
            throw DebugActionException("Nom ou identifiant de collection invalide")
        }
        if (input.players.any { it.condition != null && it.condition != "UP" && it.condition != "MAX" }) {
            throw DebugActionException("Condition invalide : choisissez Vide, UP ou MAX")
        }
        for (section in Section.values()) {
            val items = section.items(input)
            if (items.distinctBy { it.cardId }.size != items.size ||
                items.any { it.cardId <= 0 || it.quantity !in 1..32767 || (section != Section.PLAYERS && it.condition != null) }
            ) throw DebugActionException("Carte en double, condition ou quantité invalide")
        }
        return transaction(InazumaDatabaseFactory.db) {
            val db = connection.connection as Connection
            val sql = if (id == null) "INSERT INTO collection (name) VALUES (?)" else
                "UPDATE collection SET name = ?, updated_at = clock_timestamp() WHERE id = ? AND deleted_at IS NULL AND $VERSION = ?"
            val saved = db.prepareStatement("$sql RETURNING id, $VERSION").use { statement ->
                statement.setString(1, input.name.trim())
                if (id != null) {
                    statement.setLong(2, id)
                    statement.setString(3, input.version)
                }
                statement.executeQuery().use { result ->
                    if (!result.next()) throw DebugActionException("Collection modifiée ou supprimée. Actualisez la liste.")
                    input.copy(name = input.name.trim(), id = result.getLong(1), version = result.getString(2))
                }
            }
            try {
                for (section in Section.values()) db.sync(section, saved.id!!, section.items(saved))
            } catch (error: SQLException) {
                if (error.sqlState == "23503") throw DebugActionException("Carte introuvable")
                throw error
            }
            saved
        }
    }

    private fun Connection.sync(section: Section, id: Long, items: List<DebugCollectionItemDTO>) {
        val table = section.table
        val cards = if (section == Section.PLAYERS || section == Section.PLAYER_REWARDS) "player_card" else "technique_card"
        val ids = createArrayOf("bigint", items.map { it.cardId }.toTypedArray())
        // Keep existing links when a card becomes unavailable, but prevent new ones.
        prepareStatement(
            """
            SELECT 1 FROM $cards c
            WHERE c.id = ANY (?) AND c.is_available IS NOT TRUE
              AND NOT EXISTS (
                  SELECT 1 FROM $table link
                  WHERE link.id_collection = ? AND link.id_card = c.id AND link.deleted_at IS NULL
              )
            LIMIT 1
            """.trimIndent()
        ).use {
            it.setArray(1, ids)
            it.setLong(2, id)
            it.executeQuery().use { result ->
                if (result.next()) throw DebugActionException("Une carte sélectionnée est indisponible")
            }
        }
        prepareStatement("UPDATE $table SET deleted_at = now() WHERE id_collection = ? AND deleted_at IS NULL AND NOT (id_card = ANY (?))").use {
            it.setLong(1, id)
            it.setArray(2, ids)
            it.executeUpdate()
        }
        if (items.isEmpty()) return
        val players = section == Section.PLAYERS
        val column = if (players) ", condition" else ""
        val value = if (players) ", ?" else ""
        val update = if (players) ", condition = excluded.condition" else ""
        prepareStatement(
            """
            INSERT INTO $table (id_collection, id_card, quantity$column) VALUES (?, ?, ?$value)
            ON CONFLICT (id_collection, id_card) DO UPDATE SET
                quantity = excluded.quantity, deleted_at = NULL$update
            """.trimIndent()
        ).use { statement ->
            for (item in items) {
                statement.setLong(1, id)
                statement.setLong(2, item.cardId)
                statement.setInt(3, item.quantity)
                if (players) statement.setString(4, item.condition)
                statement.addBatch()
            }
            statement.executeBatch()
        }
    }
}
