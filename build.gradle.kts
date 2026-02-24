plugins {
    id("java")
    id("org.jetbrains.intellij.platform") version "2.11.0"
}

group = providers.gradleProperty("pluginGroup").get()
version = providers.gradleProperty("pluginVersion").get()

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
}

dependencies {
    intellijPlatform {
        val platformType = providers.gradleProperty("platformType").orNull?.uppercase() ?: "IC"
        val platformVersion = providers.gradleProperty("platformVersion").get()
        when (platformType) {
            "IU" -> intellijIdeaUltimate(platformVersion)
            else -> intellijIdeaCommunity(platformVersion)
        }

        providers.gradleProperty("platformPlugins")
            .orNull
            ?.split(",")
            ?.map(String::trim)
            ?.filter(String::isNotEmpty)
            ?.forEach(::bundledPlugin)
    }
}

intellijPlatform {
    pluginConfiguration {
        name = providers.gradleProperty("pluginName")
        version = providers.gradleProperty("pluginVersion")
        ideaVersion {
            sinceBuild = "242"
        }
    }
}

tasks {
    wrapper {
        gradleVersion = "8.13"
    }

    withType<JavaCompile> {
        options.encoding = "UTF-8"
        options.release.set(21)
    }
}
