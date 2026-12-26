package com.example.inazuma.repository

import com.example.inazuma.entity.*
import com.example.inazuma.dto.*
import com.example.inazuma.service.*
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.dao.with
import java.util.UUID

object LineupCounters : Table("lineup_counter") {
    val owner = uuid("user_id")
    val iteration = long("iteration")
    override val primaryKey = PrimaryKey(owner)
}

class LineupRepository(private val owner: UUID) {
    fun affectedTeams(donors: List<Long>) = (LineupPlayers innerJoin Lineups)
        .select(LineupPlayers.lineup).where { (Lineups.userId eq owner) and (LineupPlayers.card inList donors) }
        .map { it[LineupPlayers.lineup].value }.distinct().sorted()

    fun applyFusion(request: FusionRequest): Boolean {
        // Only typed UUID, Long and enum literals enter this statement.
        fun ids(values: List<Long>) = values.joinToString(",", "ARRAY[", "]::bigint[]")
        val sql = "SELECT public.fuse_card('$owner', ${request.target}, ${request.model}, " +
            "${ids(request.donors)}, ${ids(request.favorites)}, '${request.effect.name}')"
        return org.jetbrains.exposed.sql.transactions.TransactionManager.current().exec(sql) {
            it.next() && it.getBoolean(1)
        } == true
    }

    fun teams() = Lineup.find { Lineups.userId eq owner }.toList()

    fun team(id: Long) = Lineup.find { (Lineups.id eq id) and (Lineups.userId eq owner) }
        .forUpdate().singleOrNull() ?: throw NoSuchElementException()

    fun titles() = Lineups.select(Lineups.title).where { Lineups.userId eq owner }.map { it[Lineups.title] }.toSet()

    fun next(reserve: Boolean, titles: Set<String> = titles()): String {
        val previous = LineupCounters.selectAll().where { LineupCounters.owner eq owner }
            .singleOrNull()?.get(LineupCounters.iteration)
        var n = previous ?: 0L
        var title: String
        do {
            n = Math.incrementExact(n)
            title = "Composition " + n.toString().padStart(2, '0')
        } while (title in titles)
        if (reserve) {
            require(titles.size < 99) { "Limite de 99 compositions atteinte." }
            if (previous == null) LineupCounters.insert {
                it[LineupCounters.owner] = this@LineupRepository.owner
                it[iteration] = n
            } else LineupCounters.update({ LineupCounters.owner eq owner }) { it[iteration] = n }
        }
        return title
    }

    fun placements(team: Lineup) = LineupPlayers.selectAll().where { LineupPlayers.lineup eq team.id }
        .map { Placement(it[LineupPlayers.coordinates].value, it[LineupPlayers.card].value) }

    fun replace(team: Lineup, slots: List<Placement>) {
        LineupPlayers.deleteWhere { lineup eq team.id }
        LineupPlayers.batchInsert(slots, shouldReturnGeneratedValues = false) {
            this[LineupPlayers.lineup] = team.id
            this[LineupPlayers.coordinates] = it.coordinatesId
            this[LineupPlayers.card] = it.cardId
        }
    }

    fun grid() = PitchCoordinates.all().with(PitchCoordinates::zone, PitchCoordinates::type)
        .map(PitchCoordinatesDTO::fromEntity)

    fun cards(ids: List<Long>? = null): List<BuilderCard> {
        if (ids != null && ids.isEmpty()) return emptyList()
        val positions = Positions.selectAll().associateBy { it[Positions.id] }
        val query = (UserCards innerJoin PlayerCards innerJoin PlayerVariants)
            .select(UserCards.id, UserCards.playerCard, UserCards.isUpgraded, UserCards.isMaxed, UserCards.isFavorite,
                UserCards.isFoil, UserCards.isPrismatic, UserCards.isFullArt, UserCards.isLocked, PlayerVariants.position, PlayerVariants.secondPosition, PlayerVariants.player)
            .where { UserCards.userId eq owner }.orderBy(UserCards.id)
        if (ids != null) query.andWhere { UserCards.id inList ids }.forUpdate()
        val numbers = mutableMapOf<Long, Int>()
        return query.map { row ->
            val model = row[UserCards.playerCard].value
            val active = listOfNotNull(row[PlayerVariants.position],
                row[PlayerVariants.secondPosition].takeIf { row[UserCards.isUpgraded] })
                .map { positions.getValue(it) }
            val eligibility = Eligibility(row[PlayerVariants.player].value,
                active.filter { it[Positions.label] != "GAR" }.map { it[Positions.pitchZone].value }.toSet(),
                active.any { it[Positions.label] == "GAR" })
            BuilderCard(row[UserCards.id].value, model, eligibility, row[UserCards.isUpgraded],
                row[UserCards.isMaxed], row[UserCards.isFavorite], row[UserCards.isFoil], row[UserCards.isPrismatic], row[UserCards.isFullArt], row[UserCards.isLocked], numbers.merge(model, 1, Int::plus)!!)
        }
    }
}
