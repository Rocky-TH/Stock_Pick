plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.detekt)
}

dependencies {
    implementation(project(":core:common"))
    implementation(project(":core:model"))
    implementation(libs.kotlinx.coroutines.core)

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.jupiter.engine)
}

tasks.test {
    useJUnitPlatform()
}

/**
 * 命令行回测：用与 App 完全相同的规则代码跑历史日线。
 *
 * gradle :domain:strategy:backtest -Pcsv=tests/backtest/data/klines_2026.csv \
 *   -PbacktestArgs="--start 2026-11-02 --end 2026-11-30 --max-per-day 3"
 */
tasks.register<JavaExec>("backtest") {
    group = "verification"
    description = "用历史日线 CSV 跑策略回测，输出 Markdown 统计"
    mainClass.set("com.stockpick.domain.strategy.tool.BacktestCli")
    classpath = sourceSets["main"].runtimeClasspath
    val dataPath = providers.gradleProperty("csv").getOrElse("tests/backtest/data/klines_2026.csv")
    args = listOf("--csv", rootProject.file(dataPath).path) + (project.findProperty("backtestArgs")
        ?.toString()?.split(" ") ?: emptyList())
}
