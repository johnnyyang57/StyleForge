plugins {
    java
}

group = "com.example.styleforge"
version = "1.0.0"

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(25))
    }
}

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://repo.codemc.io/repository/maven-releases/")
    maven("https://jitpack.io")
    maven("https://repo.codemc.org/repository/maven-public/")
}

dependencies {
    compileOnly("io.papermc.paper:paper-api:26.3.build.+")
    compileOnly("com.github.retrooper:packetevents-spigot:2.14.0")
    // VaultAPI's published POM pulls the legacy org.bukkit:bukkit artifact.
    // Paper API already supplies Bukkit classes; exclude the duplicate capability.
    compileOnly("com.github.MilkBowl:VaultAPI:1.7") {
        isTransitive = false
    }
    // Optional SkinsRestorer public API; runtime plugin is declared as softdepend.
    compileOnly("net.skinsrestorer:skinsrestorer-api:15.12.6")
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(25)
}

tasks.named<Jar>("jar") {
    archiveBaseName.set("StyleForge")
    archiveVersion.set("1.0.0")
    destinationDirectory.set(layout.projectDirectory.dir("dist"))
}

tasks.withType<AbstractArchiveTask>().configureEach {
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
}
