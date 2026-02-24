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
    val buildPluginZip = named<Zip>("buildPlugin")
    val bundledServerScript = providers.provider {
        val hyphenated = layout.projectDirectory.file("intellij-mcp-server.py").asFile
        val underscored = layout.projectDirectory.file("intellij_mcp_server.py").asFile
        when {
            hyphenated.exists() -> hyphenated
            underscored.exists() -> underscored
            else -> hyphenated
        }
    }
    val bundledPropertiesFile = providers.provider {
        file("${System.getProperty("user.home")}/.config/intellij-mcp/intellij-mcp.properties")
    }

    register<Zip>("bundleArtifacts") {
        group = "distribution"
        description = "Bundles plugin ZIP, MCP server script, and user properties into one artifact ZIP."
        dependsOn(buildPluginZip)

        archiveFileName.set("intellij-mcp-artifacts.zip")
        destinationDirectory.set(layout.buildDirectory.dir("distributions"))

        from(buildPluginZip.flatMap { it.archiveFile }) {
            into("intellij-mcp-artifacts")
        }
        from(bundledServerScript) {
            into("intellij-mcp-artifacts")
            rename { "intellij-mcp-server.py" }
        }
        from(bundledPropertiesFile) {
            into("intellij-mcp-artifacts")
        }

        doFirst {
            val script = bundledServerScript.get()
            if (!script.exists()) {
                throw GradleException(
                    "Missing server script. Expected one of: "
                        + layout.projectDirectory.file("intellij-mcp-server.py").asFile.absolutePath
                        + " or "
                        + layout.projectDirectory.file("intellij_mcp_server.py").asFile.absolutePath
                )
            }

            val propertiesFile = bundledPropertiesFile.get()
            if (!propertiesFile.exists()) {
                throw GradleException(
                    "Missing properties file: ${propertiesFile.absolutePath}"
                )
            }
        }
    }

    wrapper {
        gradleVersion = "8.13"
    }

    withType<JavaCompile> {
        options.encoding = "UTF-8"
        options.release.set(21)
    }
}
