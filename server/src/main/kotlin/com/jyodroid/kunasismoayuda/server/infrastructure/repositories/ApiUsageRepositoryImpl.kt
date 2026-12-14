package com.jyodroid.kunasismoayuda.server.infrastructure.repositories

import com.jyodroid.kunasismoayuda.server.config.DatabaseFactory
import com.jyodroid.kunasismoayuda.server.domain.repositories.ApiUsageRepository
import com.jyodroid.kunasismoayuda.server.infrastructure.tables.ApiUsage
import org.jetbrains.exposed.sql.SqlExpressionBuilder
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.greater
import org.jetbrains.exposed.sql.SqlExpressionBuilder.less
import org.jetbrains.exposed.sql.SqlExpressionBuilder.minus
import org.jetbrains.exposed.sql.SqlExpressionBuilder.plus
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insertIgnore
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update

/**
 * Postgres-backed usage counter. Every write is a single conditional `UPDATE … SET count = count ± 1`
 * (after an `INSERT … ON CONFLICT DO NOTHING` seeds the row), so concurrent callers can't both pass the
 * cap: Postgres serializes the row update, and the `count < limit` guard is re-checked under that lock.
 * Persistence means the monthly count survives restarts, unlike an in-memory counter.
 */
class ApiUsageRepositoryImpl : ApiUsageRepository {

    private fun seed(feature: String, period: String) {
        ApiUsage.insertIgnore {
            it[ApiUsage.feature] = feature
            it[ApiUsage.period] = period
            it[count] = 0
        }
    }

    private fun row(feature: String, period: String) =
        (ApiUsage.feature eq feature) and (ApiUsage.period eq period)

    override fun tryConsume(feature: String, period: String, limit: Int): Boolean {
        if (!DatabaseFactory.initialized) return true // no store → don't block (dev)
        return transaction {
            seed(feature, period)
            val updated = ApiUsage.update({ row(feature, period) and (ApiUsage.count less limit) }) {
                with(SqlExpressionBuilder) { it.update(count, count + 1) }
            }
            updated > 0
        }
    }

    override fun increment(feature: String, period: String) {
        if (!DatabaseFactory.initialized) return
        transaction {
            seed(feature, period)
            ApiUsage.update({ row(feature, period) }) {
                with(SqlExpressionBuilder) { it.update(count, count + 1) }
            }
        }
    }

    override fun release(feature: String, period: String) {
        if (!DatabaseFactory.initialized) return
        transaction {
            ApiUsage.update({ row(feature, period) and (ApiUsage.count greater 0) }) {
                with(SqlExpressionBuilder) { it.update(count, count - 1) }
            }
        }
    }

    override fun countFor(feature: String, period: String): Int {
        if (!DatabaseFactory.initialized) return 0
        return transaction {
            ApiUsage.selectAll()
                .where { row(feature, period) }
                .singleOrNull()?.get(ApiUsage.count) ?: 0
        }
    }
}
