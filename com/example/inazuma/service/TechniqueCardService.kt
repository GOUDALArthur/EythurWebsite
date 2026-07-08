fun getTechniqueCardsForUser(userId: String): List<TechniqueCardDTO> = transaction {
    val allAvailableCards = getAvailableCards()

    val userUuid = UUID.fromString(userId)

    // Retrieve card IDs from InventoryTechniques by userId
    val userCardIds = InventoryTechniques
        .select { InventoryTechniques.userId eq userUuid }
        .map { it[InventoryTechniques.card].value }

    // Update the "isAvailable" flag based on the user's possession
    allAvailableCards.map { card ->
        val isObtained = userCardIds.contains(card.id)
        card.copy(isAvailable = isObtained)
    }
}
