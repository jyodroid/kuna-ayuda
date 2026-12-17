package com.jyodroid.kunasismoayuda.server.di

import com.jyodroid.kunasismoayuda.server.ai.AnthropicClient
import com.jyodroid.kunasismoayuda.server.config.DbEnvParser
import com.jyodroid.kunasismoayuda.server.domain.repositories.AdminUserRepository
import com.jyodroid.kunasismoayuda.server.domain.repositories.ApiUsageRepository
import com.jyodroid.kunasismoayuda.server.domain.repositories.AuditRepository
import com.jyodroid.kunasismoayuda.server.domain.repositories.ClassifyCacheRepository
import com.jyodroid.kunasismoayuda.server.domain.repositories.DisasterRepository
import com.jyodroid.kunasismoayuda.server.domain.repositories.PhotoRepository
import com.jyodroid.kunasismoayuda.server.domain.repositories.QuakeAlertRepository
import com.jyodroid.kunasismoayuda.server.domain.repositories.ReportRepository
import com.jyodroid.kunasismoayuda.server.domain.repositories.ResourceBoardRepository
import com.jyodroid.kunasismoayuda.server.domain.repositories.SearchRepository
import com.jyodroid.kunasismoayuda.server.domain.repositories.ShelterRepository
import com.jyodroid.kunasismoayuda.server.domain.repositories.SosRepository
import com.jyodroid.kunasismoayuda.server.infrastructure.repositories.AdminUserRepositoryImpl
import com.jyodroid.kunasismoayuda.server.infrastructure.repositories.ApiUsageRepositoryImpl
import com.jyodroid.kunasismoayuda.server.infrastructure.repositories.AuditRepositoryImpl
import com.jyodroid.kunasismoayuda.server.infrastructure.repositories.ClassifyCacheRepositoryImpl
import com.jyodroid.kunasismoayuda.server.infrastructure.repositories.DisasterRepositoryImpl
import com.jyodroid.kunasismoayuda.server.infrastructure.repositories.PhotoRepositoryImpl
import com.jyodroid.kunasismoayuda.server.infrastructure.PostgresAlertLeader
import com.jyodroid.kunasismoayuda.server.infrastructure.repositories.QuakeAlertRepositoryImpl
import com.jyodroid.kunasismoayuda.server.infrastructure.repositories.ReportRepositoryImpl
import com.jyodroid.kunasismoayuda.server.infrastructure.repositories.ResourceBoardRepositoryImpl
import com.jyodroid.kunasismoayuda.server.infrastructure.repositories.SearchReportRepositoryImpl
import com.jyodroid.kunasismoayuda.server.infrastructure.repositories.ShelterRepositoryImpl
import com.jyodroid.kunasismoayuda.server.infrastructure.repositories.SosRepositoryImpl
import com.jyodroid.kunasismoayuda.server.services.AdminService
import com.jyodroid.kunasismoayuda.server.services.AuditService
import com.jyodroid.kunasismoayuda.server.services.AuthService
import com.jyodroid.kunasismoayuda.server.services.DisasterIngestionService
import com.jyodroid.kunasismoayuda.server.services.ExpiryService
import com.jyodroid.kunasismoayuda.server.services.PurgeService
import com.jyodroid.kunasismoayuda.server.services.FireService
import com.jyodroid.kunasismoayuda.server.services.UsageLimiter
import com.jyodroid.kunasismoayuda.server.services.AlertLeader
import com.jyodroid.kunasismoayuda.server.services.DryRunAlertSender
import com.jyodroid.kunasismoayuda.server.services.FcmAlertSender
import com.jyodroid.kunasismoayuda.server.services.FcmCredentials
import com.jyodroid.kunasismoayuda.server.services.FcmSetup
import com.jyodroid.kunasismoayuda.server.services.QuakeAlertMode
import com.jyodroid.kunasismoayuda.server.services.QuakeAlertConfig
import com.jyodroid.kunasismoayuda.server.services.QuakeAlertSender
import com.jyodroid.kunasismoayuda.server.services.QuakeAlertService
import com.jyodroid.kunasismoayuda.server.services.QuakeAlertTester
import com.jyodroid.kunasismoayuda.server.services.QuakeService
import com.jyodroid.kunasismoayuda.server.services.ResourceBoardService
import com.jyodroid.kunasismoayuda.server.services.SearchService
import com.jyodroid.kunasismoayuda.server.services.ShelterService
import com.jyodroid.kunasismoayuda.server.services.SosService
import com.jyodroid.kunasismoayuda.server.upstream.FactCheckClient
import com.jyodroid.kunasismoayuda.server.upstream.GdacsSource
import com.jyodroid.kunasismoayuda.server.upstream.HttpClientFactory
import com.jyodroid.kunasismoayuda.server.upstream.FireSource
import com.jyodroid.kunasismoayuda.server.upstream.FirmsSource
import com.jyodroid.kunasismoayuda.server.upstream.GdacsFireSource
import com.jyodroid.kunasismoayuda.server.upstream.QuakeAlertFeed
import com.jyodroid.kunasismoayuda.server.upstream.QuakeSource
import com.jyodroid.kunasismoayuda.server.upstream.ReliefWebSource
import com.jyodroid.kunasismoayuda.server.upstream.SgcSource
import com.jyodroid.kunasismoayuda.server.upstream.UsgsSource
import io.ktor.client.HttpClient
import org.koin.core.qualifier.named
import org.koin.dsl.module
import org.slf4j.LoggerFactory

val networkModule = module {
    single<HttpClient> { HttpClientFactory.create() }
    single {
        AnthropicClient(
            http = get(),
            apiKey = System.getenv("ANTHROPIC_KUNA_API_KEY"),
            // Cheap default for short structured extraction; override with ANTHROPIC_MODEL (e.g.
            // claude-sonnet-5-5) if you want higher-quality classification at higher cost.
            model = System.getenv("ANTHROPIC_MODEL")?.takeIf { it.isNotBlank() } ?: AnthropicClient.DEFAULT_MODEL,
        )
    }
    single { FactCheckClient(http = get(), apiKey = System.getenv("FACT_CHECK_API_KEY")) }
}

val upstreamModule = module {
    single<QuakeSource>(named("primary")) { SgcSource(get()) }
    single { UsgsSource(get()) }
    single<QuakeSource>(named("fallback")) { get<UsgsSource>() }
    // Alert feeds, in lead order. Phase 4 adds SGC + EMSC (a second feed also corroborates).
    single<List<QuakeAlertFeed>>(named("alertFeeds")) { listOf(get<UsgsSource>()) }
    single {
        FirmsSource(
            client = get(),
            mapKey = System.getenv("FIRMS_MAP_KEY"),
            sensors = FirmsSource.sensorsFromEnv(System.getenv("FIRMS_SENSORS")),
        )
    }
    single<FireSource>(named("firePrimary")) { get<FirmsSource>() }
    single<FireSource>(named("fireFallback")) { GdacsFireSource(get()) }
    single { GdacsSource(get()) }
    single { ReliefWebSource(get()) }
}

val repositoryModule = module {
    single<ShelterRepository> { ShelterRepositoryImpl() }
    single<ResourceBoardRepository> { ResourceBoardRepositoryImpl() }
    single<SearchRepository> { SearchReportRepositoryImpl() }
    single<PhotoRepository> { PhotoRepositoryImpl() }
    single<SosRepository> { SosRepositoryImpl() }
    single<AdminUserRepository> { AdminUserRepositoryImpl() }
    single<DisasterRepository> { DisasterRepositoryImpl() }
    single<ReportRepository> { ReportRepositoryImpl() }
    single<ApiUsageRepository> { ApiUsageRepositoryImpl() }
    single<ClassifyCacheRepository> { ClassifyCacheRepositoryImpl() }
    single<AuditRepository> { AuditRepositoryImpl() }
    single<QuakeAlertRepository> { QuakeAlertRepositoryImpl() }
}

val serviceModule = module {
    single {
        QuakeService(
            primary = get(named("primary")),
            fallback = get(named("fallback")),
        )
    }
    single {
        FireService(
            primary = get(named("firePrimary")),
            fallback = get(named("fireFallback")),
            firms = get(),
        )
    }
    single { ShelterService(get()) }
    single { UsageLimiter(get(), UsageLimiter.limitsFromEnv()) }
    single { ResourceBoardService(get(), get(), get(), get(), get()) }
    single { SearchService(get()) }
    single { SosService(get()) }
    single { AuthService(get(), get()) }
    single { AdminService(get()) }
    // AuditService(audit, adminUsers, shelters, board, sos, search) — resolved by type.
    single { AuditService(get(), get(), get(), get(), get(), get()) }
    single { DisasterIngestionService(get(), get(), get(), get()) }
    single { ExpiryService(get(), get()) }
    single { PurgeService(get(), get(), get(), get()) }
    // Koin can't hold null: wrap the optional credential (parsed once, so a bad key logs once).
    single { FcmSetup(FcmCredentials.fromEnv()) }
    single {
        val config = QuakeAlertConfig.fromEnv()
        // LIVE without a usable FCM credential can't send: fall back to DRY_RUN (never silently "live").
        // LIVE without a database can't remember what it sent: a restart would re-send. Same fallback.
        val log = LoggerFactory.getLogger("QuakeAlerts")
        when {
            config.mode != QuakeAlertMode.LIVE -> config
            get<FcmSetup>().credentials == null -> {
                log.error("[quake-alerts] QUAKE_ALERTS_MODE=live but FCM_SERVICE_ACCOUNT is missing or invalid — running DRY_RUN.")
                config.copy(mode = QuakeAlertMode.DRY_RUN)
            }
            !DbEnvParser.isConfigured() -> {
                log.error("[quake-alerts] QUAKE_ALERTS_MODE=live needs a database (dedupe across restarts) — running DRY_RUN.")
                config.copy(mode = QuakeAlertMode.DRY_RUN)
            }
            else -> config
        }
    }
    // With a database, one process leads (advisory lock) so two dynos / a preboot overlap never both send.
    single<AlertLeader> { if (DbEnvParser.isConfigured()) PostgresAlertLeader() else AlertLeader.ALWAYS }
    single<QuakeAlertSender> {
        val creds = get<FcmSetup>().credentials
        if (get<QuakeAlertConfig>().mode == QuakeAlertMode.LIVE && creds != null) FcmAlertSender(get(), creds) else DryRunAlertSender()
    }
    single { QuakeAlertTester(get(), get()) }
    single {
        QuakeAlertService(feeds = get(named("alertFeeds")), repository = get(), sender = get(), config = get(), leader = get())
    }
}

val appModules = listOf(networkModule, upstreamModule, repositoryModule, serviceModule)
