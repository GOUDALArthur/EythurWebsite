package com.example.inazuma.database

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import org.jetbrains.exposed.sql.Database

object InazumaDatabaseFactory {

    lateinit var db: Database
        private set

    fun init(url: String, user: String, pass: String) {
        val config = HikariConfig().apply {
            jdbcUrl = url
            username = user
            password = pass
            driverClassName = "org.postgresql.Driver"
            maximumPoolSize = 3
            isAutoCommit = false
            transactionIsolation = "TRANSACTION_REPEATABLE_READ"
            validate()
        }
        db = Database.connect(HikariDataSource(config))
    }
}