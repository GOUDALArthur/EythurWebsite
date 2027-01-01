package com.example.inazuma.database

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import org.jetbrains.exposed.sql.Database

object InazumaDatabaseFactory {

    lateinit var db: Database
        private set

    fun init(url: String, user: String, pass: String, applicationName: String? = null): HikariDataSource {
        val config = HikariConfig().apply {
            jdbcUrl = url
            username = user
            password = pass
            driverClassName = "org.postgresql.Driver"
            maximumPoolSize = 3
            isAutoCommit = false
            transactionIsolation = "TRANSACTION_REPEATABLE_READ"
            if (!applicationName.isNullOrBlank() && !url.contains("ApplicationName=", ignoreCase = true)) {
                addDataSourceProperty("ApplicationName", applicationName)
            }
            validate()
        }
        return HikariDataSource(config).also { db = Database.connect(it) }
    }
}