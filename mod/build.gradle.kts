plugins {
    kotlin("jvm")
    id("net.fabricmc.fabric-loom") version "1.17-SNAPSHOT"
}

// Імена властивостей — snake_case, як у fabric-example-mod; делегат `by project`
// вимагав би точного збігу імені, тож читаємо явно.
val minecraftVersion = providers.gradleProperty("minecraft_version").get()
val loaderVersion = providers.gradleProperty("loader_version").get()
val fabricApiVersion = providers.gradleProperty("fabric_api_version").get()
val fabricKotlinVersion = providers.gradleProperty("fabric_kotlin_version").get()

loom {
    // Мод клієнт-серверний, тож межа між сторонами тримається розкладкою, а не
    // дисципліною: `src/client` бачить net.minecraft.client, `src/main` — ні.
    // Клієнтський тип, що протік у спільний код, тепер не рантайм-падіння на
    // виділеному сервері, а помилка компіляції.
    splitEnvironmentSourceSets()

    // One widened field, for Fool's `Shapeshifting` — see the file itself for why. An access
    // widener changes visibility only; it injects nothing, so it sits below a mixin in the same
    // hook search order, not beside it.
    accessWidenerPath = file("src/main/resources/mysteries_above.accesswidener")

    mods {
        register("mysteries_above") {
            sourceSet(sourceSets.main.get())
            sourceSet(sourceSets["client"])
        }
    }

    // Second client for testing abilities that need another live player (marks,
    // zones, targeting). Own game dir and username so it doesn't collide with the
    // default client on options.txt/logs/latest.log or the server's username check.
    runs {
        create("client2") {
            inherit(getByName("client"))
            runDir("run-client2")
            programArgs("--username", "Tester2")
        }
        // A third player: abilities that tell a struck one from an onlooker (Awe's dragon) need both beside the caster.
        create("client3") {
            inherit(getByName("client"))
            runDir("run-client3")
            programArgs("--username", "Tester3")
        }
        // A fixed name for the first client too, so ops.json on the dev server keeps working
        // across launches. Set after client2 inherits, or client2 would get two --username.
        getByName("client") {
            programArgs("--username", "Tester1")
        }
    }
}

// Game tests: a real world for what a unit test cannot reach — a creature's mind on a living body
// (phase 12). Their own source set (`src/gametest`) and their own tiny mod, so nothing of them ships.
// `runGameTest` runs the server tests headless; `runClientGameTest` opens a real client and takes
// screenshots of what the creatures look like.
fabricApi {
    configureTests {
        createSourceSet = true
        modId = "mysteries_above_gametest"
        eula = true
    }
}

// `-Pvulkan` runs the client tests on the Vulkan backend. The test client resets every option to its
// default, the preferred backend too, so it goes in as the launch argument that overrides the setting.
if (providers.gradleProperty("vulkan").isPresent) {
    tasks.withType<JavaExec>().matching { it.name == "runClientGameTest" }.configureEach {
        args("--graphicsBackend", "vulkan")
    }
}

// The last client test leaves this file behind (`TestRun`). A game that went down halfway used to end in "BUILD SUCCESSFUL".
tasks.withType<JavaExec>().matching { it.name == "runClientGameTest" }.configureEach {
    val done = layout.buildDirectory.file("run/clientGameTest/client-tests-done").get().asFile
    doFirst { done.delete() }
    doLast { check(done.exists()) { "The client tests did not come to their end: the game stopped halfway" } }
}

// `-Piris` runs the clients (dev and test) under Iris + Sodium with Complementary Reimagined on, the pack
// the rules measure against. A pack swaps every pipeline for its own programs, so anything drawn by a
// custom shader has to be checked this way. Nothing of it reaches the mod's own dependencies.
if (providers.gradleProperty("iris").isPresent) {
    repositories { maven("https://api.modrinth.com/maven") { content { includeGroup("maven.modrinth") } } }
    val shaderPack = configurations.create("shaderPack") { isTransitive = false }
    dependencies {
        "clientRuntimeOnly"("maven.modrinth:iris:1.11.4+26.2-fabric")
        "clientRuntimeOnly"("maven.modrinth:sodium:mc26.2-0.9.2-fabric")
        shaderPack("maven.modrinth:complementary-reimagined:r5.9.3@zip")
    }
    // A plain copy, not a `Copy` task: that one fingerprints its whole destination, and `run` is a live
    // game directory (the dev server writes there), which hung the launch.
    fun installPack(name: String, runDir: String) = tasks.register(name) {
        mustRunAfter(tasks.matching { it.name == "deleteGameTestRunDir" })
        doLast {
            val pack = shaderPack.singleFile
            val dir = file(runDir)
            pack.copyTo(dir.resolve("shaderpacks/${pack.name}"), overwrite = true)
            dir.resolve("config").mkdirs()
            dir.resolve("config/iris.properties").writeText("enableShaders=true\nshaderPack=${pack.name}\n")
        }
    }
    val testPack = installPack("installTestShaderPack", "build/run/clientGameTest")
    val devPack = installPack("installDevShaderPack", "run")
    val secondPack = installPack("installSecondShaderPack", "run-client2")
    tasks.matching { it.name == "runClientGameTest" }.configureEach { dependsOn(testPack) }
    tasks.matching { it.name == "runClient" }.configureEach { dependsOn(devPack) }
    tasks.matching { it.name == "runClient2" }.configureEach { dependsOn(secondPack) }
}

// `-Ponly=fool` runs only the game tests with that word in their name, server and client alike, so a
// run does not wait through every other scene first. The server filter is vanilla's test selector
// and takes one word: of a list, `-Ponly=tower_detective,tower_student`, it is the first, and the client takes them all.
providers.gradleProperty("only").orNull?.lowercase()?.let { only ->
    tasks.withType<JavaExec>().matching { it.name == "runGameTest" }.configureEach {
        systemProperty("fabric-api.gametest.filter", "*:*${only.substringBefore(",")}*")
    }
    tasks.withType<JavaExec>().matching { it.name == "runClientGameTest" }.configureEach {
        systemProperty("mysteries.gametest.only", only)
    }
}

dependencies {
    // Рядка `mappings` тут навмисно немає: на 26.x гра вже не обфускована
    // (yarn зупинився на 1.21.11, intermediary віддає сентинел 0.0.0), і loom
    // розбирається сам. Звірено з fabric-example-mod@26.2, який збирається так само.
    minecraft("com.mojang:minecraft:$minecraftVersion")

    implementation("net.fabricmc:fabric-loader:$loaderVersion")
    implementation("net.fabricmc.fabric-api:fabric-api:$fabricApiVersion")
    implementation("net.fabricmc:fabric-language-kotlin:$fabricKotlinVersion")

    implementation(project(":core"))
    // core їде всередину джара мода — окремо його ніхто не ставитиме.
    include(project(":core"))

    // Юніт-тести без гри. Перевіряється те, що Minecraft і не потребує: черга тіків,
    // диспетчер корутин, семантика реєстру сесій. Ігровий світ тут не піднімається —
    // саме тому ці тести й швидкі.
    testImplementation(platform("org.junit:junit-bom:6.1.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

// Pure client-side logic (the wheel's geometry) is tested without the game too. Only the test
// classpath sees `client`; the main source set still cannot.
sourceSets.test {
    compileClasspath += sourceSets["client"].output
    runtimeClasspath += sourceSets["client"].output
}

tasks.test {
    useJUnitPlatform()
    testLogging { events("passed", "skipped", "failed") }
}

kotlin { jvmToolchain(25) }

tasks.processResources {
    // Read now: the configuration cache has no project left by the time the files are copied.
    val version = project.version.toString()
    inputs.property("version", version)
    filesMatching("fabric.mod.json") {
        expand("version" to version)
    }
}
