package com.example.inazuma

import com.example.inazuma.controller.boosterRoutes
import com.example.inazuma.controller.inazumaUserRoutes
import com.example.inazuma.controller.playerCardRoutes
import com.example.inazuma.controller.techniqueCardRoutes
import com.example.inazuma.database.InazumaDatabaseFactory

import com.example.inazuma.repository.BoosterRepository
import com.example.inazuma.repository.InventoryTechniqueRepository
import com.example.inazuma.repository.PlayerCardRepository
import com.example.inazuma.repository.TechniqueCardRepository
import com.example.inazuma.repository.UserCardRepository
import com.example.inazuma.repository.UserRepository

import com.example.inazuma.service.BoosterService
import com.example.inazuma.service.PlayerCardService
import com.example.inazuma.service.UserService
import com.example.inazuma.service.TechniqueCardService
import io.ktor.server.application.*
import io.ktor.server.auth.*
import io.ktor.server.routing.*

fun Application.inazumaModule() {
    val dbUrl = environment.config.property("database.inazuma.url").getString()
    val dbUser = environment.config.property("database.inazuma.user").getString()
    val dbPassword = environment.config.property("database.inazuma.password").getString()
    InazumaDatabaseFactory.init(url = dbUrl, user = dbUser, pass = dbPassword)

    val boosterRepository = BoosterRepository()
    val inventoryTechniqueRepository = InventoryTechniqueRepository()
    val playerCardRepository = PlayerCardRepository()
    val techniqueCardRepository = TechniqueCardRepository()
    val userRepository = UserRepository()
    val userCardRepository = UserCardRepository()

    val playerCardService = PlayerCardService(playerCardRepository)
    val boosterService = BoosterService(boosterRepository, playerCardRepository, techniqueCardRepository, userCardRepository, inventoryTechniqueRepository)
    val userService = UserService(userRepository)
    val techniqueCardService = TechniqueCardService(techniqueCardRepository)

    routing {
        authenticate("auth-jwt") {
            playerCardRoutes(playerCardService = playerCardService)
            boosterRoutes(boosterService = boosterService)
            techniqueCardRoutes(techniqueCardService = techniqueCardService)
            inazumaUserRoutes(userService = userService)
        }
    }
}