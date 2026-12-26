package com.example.inazuma.controller

import com.example.inazuma.service.TeamService
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.route

fun Route.teamRoutes(teamService: TeamService) {

    route("/api/inazuma/teams") {

        // GET /api/inazuma/teams
        get {
            val teams = teamService.getAllTeams()
            call.respond(HttpStatusCode.OK, teams)
        }

    }

}