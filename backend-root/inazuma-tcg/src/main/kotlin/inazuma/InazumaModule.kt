package com.example.inazuma

import com.example.inazuma.controller.auctionRoutes
import com.example.inazuma.controller.marketQueryRoutes
import com.example.inazuma.controller.marketRealtimeRoutes
import com.example.inazuma.controller.tradeRoutes
import com.example.inazuma.service.MarketQueryService
import com.example.inazuma.service.MarketRealtimeBroker
import com.example.inazuma.service.MarketRealtimeDispatch
import com.example.inazuma.service.PostgresMarketRelay
import com.example.inazuma.service.TradeDetail
import com.example.inazuma.service.TradeService
import com.example.inazuma.service.AuctionDetail
import com.example.inazuma.service.AuctionService
import com.example.inazuma.service.MarketCommands
import com.example.inazuma.controller.lineupRoutes
import com.example.inazuma.service.LineupService
import com.example.inazuma.service.InazumaProfileRules
import com.example.inazuma.service.MarketDeadlines
import com.example.inazuma.service.MarketRules
import com.example.inazuma.service.MarketNotifications
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import com.example.inazuma.controller.boosterRoutes
import com.example.inazuma.controller.cardStuffRoutes
import com.example.inazuma.controller.debugRoutes
import com.example.inazuma.controller.elementRoutes
import com.example.inazuma.controller.inazumaUserRoutes
import com.example.inazuma.controller.playerCardRoutes
import com.example.inazuma.controller.playerRoutes
import com.example.inazuma.controller.positionRoutes
import com.example.inazuma.controller.teamRoutes
import com.example.inazuma.controller.techniqueCardRoutes
import com.example.inazuma.controller.techniqueRoutes
import com.example.inazuma.controller.techniqueStuffRoutes
import com.example.inazuma.controller.userCardRoutes
import com.example.inazuma.database.InazumaDatabaseConfig
import com.example.inazuma.database.InazumaDatabaseFactory

import com.example.inazuma.repository.BoosterRepository
import com.example.inazuma.repository.CardRarityRepository
import com.example.inazuma.repository.ElementRepository
import com.example.inazuma.repository.InventoryTechniqueRepository
import com.example.inazuma.repository.PlayerCardRepository
import com.example.inazuma.repository.PlayerRepository
import com.example.inazuma.repository.PositionRepository
import com.example.inazuma.repository.TeamRepository
import com.example.inazuma.repository.TechniqueCardRepository
import com.example.inazuma.repository.TechniqueLearningRepository
import com.example.inazuma.repository.TechniqueMasteryRepository
import com.example.inazuma.repository.TechniqueRepository
import com.example.inazuma.repository.TechniqueTypeRepository
import com.example.inazuma.repository.UserCardRepository
import com.example.inazuma.repository.UserRepository

import com.example.inazuma.service.BoosterService
import com.example.inazuma.service.CardStuffService
import com.example.inazuma.service.DebugService
import com.example.inazuma.service.ElementService
import com.example.inazuma.service.InventoryTechniqueService
import com.example.inazuma.service.PlayerCardService
import com.example.inazuma.service.PlayerService
import com.example.inazuma.service.PositionService
import com.example.inazuma.service.TeamService
import com.example.inazuma.service.UserService
import com.example.inazuma.service.TechniqueCardService
import com.example.inazuma.service.TechniqueLearningPricing
import com.example.inazuma.service.TechniqueService
import com.example.inazuma.service.TechniqueStuffService
import com.example.inazuma.service.UserCardService
import io.ktor.server.application.*
import io.ktor.server.auth.*
import io.ktor.server.routing.*
import java.util.UUID

fun Application.inazumaModule(usernames: (Set<UUID>) -> Map<UUID, String>, isAdmin: (UUID) -> Boolean) {
    val marketRules = MarketRules(environment.config.config("inazuma.market"))
    val profileRules = InazumaProfileRules(environment.config.config("inazuma.profile"))
    val dbConfig = InazumaDatabaseConfig.from(environment.config)
    log.info("Inazuma module database configured ({})", dbConfig.safeSummary())
    val pool = InazumaDatabaseFactory.init(
        url = dbConfig.appUrl,
        user = dbConfig.appUser,
        pass = dbConfig.appPassword,
        applicationName = dbConfig.appApplicationName
    )

    val boosterRepository = BoosterRepository()
    val cardRarityRepository = CardRarityRepository()
    val elementRepository = ElementRepository()
    val inventoryTechniqueRepository = InventoryTechniqueRepository()
    val playerRepository = PlayerRepository()
    val playerCardRepository = PlayerCardRepository()
    val positionRepository = PositionRepository()
    val teamRepository = TeamRepository()
    val techniqueRepository = TechniqueRepository()
    val techniqueCardRepository = TechniqueCardRepository()
    val techniqueLearningRepository = TechniqueLearningRepository()
    val techniqueMasteryRepository = TechniqueMasteryRepository()
    val techniqueTypeRepository = TechniqueTypeRepository()
    val userRepository = UserRepository()
    val userCardRepository = UserCardRepository()

    val inventoryTechniqueService = InventoryTechniqueService(inventoryTechniqueRepository)
    val boosterService = BoosterService(boosterRepository, playerCardRepository, techniqueCardRepository, userCardRepository, inventoryTechniqueService, userRepository)
    val cardStuffService = CardStuffService(cardRarityRepository)
    val elementService = ElementService(elementRepository)
    val playerService = PlayerService(playerRepository)
    val playerCardService = PlayerCardService(playerCardRepository)
    val positionService = PositionService(positionRepository)
    val teamService = TeamService(teamRepository)
    val techniqueLearningPricing = TechniqueLearningPricing(environment.config.config("inazuma.technique-learning"))
    val techniqueService = TechniqueService(techniqueRepository, techniqueLearningPricing)
    val techniqueCardService = TechniqueCardService(techniqueCardRepository, inventoryTechniqueService)
    val techniqueStuffService = TechniqueStuffService(techniqueTypeRepository, techniqueMasteryRepository)
    val userService = UserService(userRepository, profileRules)
    val userCardService = UserCardService(
        userCardRepository, inventoryTechniqueService, techniqueCardRepository, techniqueLearningRepository,
        userRepository, techniqueLearningPricing
    )
    val debugService = DebugService(playerCardRepository, techniqueCardRepository, userCardRepository,
        inventoryTechniqueRepository, techniqueLearningRepository, userRepository, userCardService)

    val lineups = LineupService(environment.config.property("inazuma.lineup.zone-limit").getString().toInt())
    val notices = MarketNotifications(marketRules)
    val deadlines = MarketDeadlines(marketRules, notices)
    val commands = MarketCommands(marketRules)
    val auctions = AuctionService(marketRules, userRepository, deadlines, notices, commands)
    val trades = TradeService(marketRules, deadlines, notices, commands)
    val tradeDetail = TradeDetail(marketRules, deadlines, usernames)
    val detail = AuctionDetail(marketRules, deadlines, usernames)
    val marketQuery = MarketQueryService(marketRules, deadlines, commands)
    val realtimeBroker = MarketRealtimeBroker()
    MarketRealtimeDispatch.defaultBroker = realtimeBroker
    val realtimeRelay = PostgresMarketRelay(
        url = dbConfig.relayUrl,
        user = dbConfig.relayUser,
        password = dbConfig.relayPassword,
        broker = realtimeBroker,
        applicationName = dbConfig.relayApplicationName
    )
    realtimeRelay.start(this)
    val worker = deadlines.start(this)
    environment.monitor.subscribe(ApplicationStopping) {
        runBlocking {
            worker.cancelAndJoin()
            realtimeRelay.stop()
            realtimeBroker.closeAll()
            if (MarketRealtimeDispatch.defaultBroker === realtimeBroker) {
                MarketRealtimeDispatch.defaultBroker = null
            }
        }
    }
    environment.monitor.subscribe(ApplicationStopped) { pool.close() }

    routing {
        authenticate("auth-jwt") {
            auctionRoutes(auctions, detail)
            tradeRoutes(trades, tradeDetail)
            marketQueryRoutes(marketQuery)
            marketRealtimeRoutes(realtimeBroker, notices)
            lineupRoutes(lineups)
            boosterRoutes(boosterService = boosterService)
            cardStuffRoutes(cardStuffService = cardStuffService)
            debugRoutes(debugService, isAdmin)
            elementRoutes(elementService = elementService)
            inazumaUserRoutes(userService = userService)
            playerRoutes(playerService = playerService)
            playerCardRoutes(playerCardService = playerCardService)
            positionRoutes(positionService = positionService)
            teamRoutes(teamService = teamService)
            techniqueRoutes(techniqueService = techniqueService)
            techniqueCardRoutes(techniqueCardService = techniqueCardService)
            techniqueStuffRoutes(techniqueStuffService = techniqueStuffService)
            userCardRoutes(userCardService = userCardService, lineups = lineups)
        }
    }
}
