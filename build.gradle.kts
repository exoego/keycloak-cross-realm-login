import java.time.Duration
import java.util.zip.ZipFile

plugins {
    `java-library`
    jacoco
    alias(libs.plugins.errorprone)
    alias(libs.plugins.maven.publish)
}

group = "net.exoego"
version = System.getenv("RELEASE_VERSION") ?: "0.1.0-SNAPSHOT"

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
}

mavenPublishing {
    publishToMavenCentral(automaticRelease = true)
    signAllPublications()
    pom {
        name.set("keycloak-cross-realm-login")
        description.set("A Keycloak extension for a deployment with one realm for each tenant.")
        url.set("https://github.com/exoego/keycloak-cross-realm-login")
        licenses {
            license {
                name.set("The Apache License, Version 2.0")
                url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                distribution.set("repo")
            }
        }
        developers {
            developer {
                id.set("exoego")
                name.set("TATSUNO Yasuhiro")
                url.set("https://github.com/exoego")
            }
        }
        scm {
            url.set("https://github.com/exoego/keycloak-cross-realm-login")
            connection.set("scm:git:git://github.com/exoego/keycloak-cross-realm-login.git")
            developerConnection.set("scm:git:ssh://git@github.com/exoego/keycloak-cross-realm-login.git")
        }
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(21)
    options.compilerArgs.addAll(listOf("-Xlint:all", "-Werror"))
}

tasks.withType<Jar>().configureEach {
    from(files("LICENSE", "NOTICE")) {
        into("META-INF")
    }
}

repositories {
    mavenCentral()
}

jacoco {
    toolVersion = libs.versions.jacoco.get()
}

val jacocoContainerAgent = configurations.create("jacocoContainerAgent")

dependencies {
    jacocoContainerAgent("org.jacoco:org.jacoco.agent:${libs.versions.jacoco.get()}:runtime")
    errorprone(libs.errorprone.core)
    compileOnly(platform(libs.keycloak.parent))
    compileOnly(libs.bundles.keycloak.provided)
    testImplementation(platform(libs.keycloak.parent))
    testImplementation(libs.bundles.keycloak.provided)
    testImplementation(libs.archunit)
}

val testKeycloakVersion = providers.gradleProperty("testKeycloakVersion")
    .filter { it.isNotBlank() }
    .orElse(libs.versions.keycloak)

val keycloakImage = testKeycloakVersion.map { "quay.io/keycloak/keycloak:$it" }
val postgresImage = libs.versions.postgres.image.map { "postgres:$it" }
val openldapImage = libs.versions.openldap.image.map { "osixia/openldap:$it" }
val mailpitImage = libs.versions.mailpit.image.map { "axllent/mailpit:$it" }

tasks.register("printTestImages") {
    val images = listOf(keycloakImage, postgresImage, openldapImage, mailpitImage)
    doLast {
        images.forEach { println(it.get()) }
    }
}

val playwrightCli = configurations.create("playwrightCli")
dependencies {
    playwrightCli(libs.playwright)
}

val installBrowser = tasks.register<JavaExec>("installBrowser") {
    classpath = playwrightCli
    mainClass.set("com.microsoft.playwright.CLI")
    args("install")
    if (!providers.gradleProperty("chooser").isPresent) {
        args("--only-shell")
    }
    if (providers.gradleProperty("playwrightDeps").isPresent) {
        args("--with-deps")
    }
    args("chromium")
}

testing {
    suites {
        named<JvmTestSuite>("test") {
            useJUnitJupiter(libs.versions.junit)
        }

        register<JvmTestSuite>("integrationTest") {
            useJUnitJupiter(libs.versions.junit)
            dependencies {
                implementation(libs.testcontainers.keycloak)
                implementation(libs.testcontainers.postgresql)
                implementation(platform(libs.keycloak.parent))
                implementation(libs.jackson.databind)
                implementation(libs.playwright)
                implementation(libs.unboundid.ldapsdk)
                implementation(libs.jacoco.core)
                runtimeOnly(libs.slf4j.simple)
            }
            targets.all {
                testTask.configure {
                    inputs.files(tasks.jar)
                    systemProperty("keycloak.version", testKeycloakVersion.get())
                    systemProperty("keycloak.image", keycloakImage.get())
                    systemProperty("postgres.image", postgresImage.get())
                    systemProperty("openldap.image", openldapImage.get())
                    systemProperty("mailpit.image", mailpitImage.get())
                    environment("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1")
                    dependsOn(installBrowser)
                    systemProperty("browser.headed", providers.gradleProperty("headed").isPresent)
                    systemProperty("browser.chooser", providers.gradleProperty("chooser").isPresent)
                    systemProperty("provider.jar", tasks.jar.get().archiveFile.get().asFile.absolutePath)
                    val exampleDir = layout.projectDirectory.dir("docs/example")
                    inputs.dir(exampleDir)
                    systemProperty("example.dir", exampleDir.asFile.absolutePath)
                    timeout.set(Duration.ofMinutes(30))
                    val agent = jacocoContainerAgent
                    val coverageDir = layout.buildDirectory.dir("jacoco/keycloak")
                    val loadedClasses = layout.buildDirectory.dir("jacoco-classes/keycloak")
                    inputs.files(agent)
                    outputs.dir(coverageDir)
                    outputs.dir(loadedClasses)
                    doFirst {
                        for (dir in listOf(coverageDir, loadedClasses)) {
                            dir.get().asFile.deleteRecursively()
                            dir.get().asFile.mkdirs()
                        }
                        systemProperty("jacoco.agent", agent.singleFile.absolutePath)
                        systemProperty("jacoco.dir", coverageDir.get().asFile.absolutePath)
                        systemProperty("jacoco.classes", loadedClasses.get().asFile.absolutePath)
                    }
                    shouldRunAfter(tasks.test)
                }
            }
        }
    }
}

tasks.check {
    dependsOn(testing.suites.named("integrationTest"))
}

val testJavaVersion = providers.gradleProperty("testJavaVersion").orElse("21")
tasks.withType<Test>().configureEach {
    javaLauncher.set(javaToolchains.launcherFor {
        languageVersion.set(testJavaVersion.map { JavaLanguageVersion.of(it) })
    })
}

val coverageData = fileTree(layout.buildDirectory.dir("jacoco")) { include("**/*.exec") }

val coverageClasses = tasks.register("coverageClasses") {
    mustRunAfter(tasks.named("integrationTest"))
    val compiled = sourceSets.main.get().output.classesDirs
    val loaded = layout.buildDirectory.dir("jacoco-classes/keycloak")
    val target = layout.buildDirectory.dir("jacoco-classes/report")
    inputs.files(compiled)
    inputs.files(loaded)
    outputs.dir(target)
    doLast {
        val out = target.get().asFile
        out.deleteRecursively()
        compiled.forEach { dir -> if (dir.exists()) dir.copyRecursively(out, overwrite = true) }
        val dumped = Regex("""(.+)\.[0-9a-f]{16}\.class""")
        val root = loaded.get().asFile
        root.walkTopDown().filter { it.isFile }.forEach { file ->
            val name = dumped.matchEntire(file.name)?.groupValues?.get(1) ?: return@forEach
            val place = File(out, file.relativeTo(root).parentFile.path + "/" + name + ".class")
            val original = compiled.map { File(it, place.relativeTo(out).path) }.firstOrNull { it.exists() }
            if (original == null || !original.readBytes().contentEquals(file.readBytes())) {
                place.parentFile.mkdirs()
                file.copyTo(place, overwrite = true)
            }
        }
    }
}

tasks.jacocoTestReport {
    mustRunAfter(tasks.test, tasks.named("integrationTest"))
    dependsOn(coverageClasses)
    executionData.setFrom(coverageData)
    classDirectories.setFrom(layout.buildDirectory.dir("jacoco-classes/report"))
    sourceDirectories.setFrom(sourceSets.main.get().allJava.srcDirs)
    reports {
        xml.required.set(true)
        html.required.set(true)
    }
}

tasks.check {
    dependsOn(tasks.jacocoTestReport)
}

val checkMainJar = tasks.register("checkMainJar") {
    val jar = tasks.jar.flatMap { it.archiveFile }
    inputs.file(jar)
    doLast {
        val unwanted = ZipFile(jar.get().asFile).use { zip ->
            zip.entries().asSequence().map { it.name }
                .filter { it.startsWith("org/keycloak/") }
                .toList()
        }
        check(unwanted.isEmpty()) { "The main jar holds entries that must not ship: $unwanted" }
    }
}

tasks.check {
    dependsOn(checkMainJar)
}
