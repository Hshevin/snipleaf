plugins { kotlin("multiplatform") }

group = "io.github.hshevin"
version = "0.1.0"

// The test-only mode never enters an application or composite build.
val hiddenMac = gradle.parent == null && providers.gradleProperty("verifyHiddenMac").orNull == "true"
val bindings = file("src/nativeInterop/cinterop")
val linuxRoot = providers.gradleProperty("linuxSysroot").orNull?.let { file(it).absolutePath }.orEmpty()
fun gtkFlags(): List<String> {
    if (linuxRoot.isNotEmpty()) {
        val headers = listOf("gtk-3.0", "glib-2.0", "cairo", "pango-1.0", "harfbuzz", "gdk-pixbuf-2.0", "atk-1.0")
        return listOf("--sysroot=$linuxRoot", "-I$linuxRoot/usr/lib/x86_64-linux-gnu/glib-2.0/include") +
            headers.map { "-I$linuxRoot/usr/include/$it" }
    }
    if (!System.getProperty("os.name").startsWith("Linux")) return emptyList()
    val flags = providers.exec { commandLine("pkg-config", "--cflags", "gtk+-3.0") }.standardOutput.asText.get()
    return listOf("--sysroot=/") + flags.trim().split(Regex("\\s+"))
}

kotlin {
    for (target in listOf(macosArm64(), linuxX64(), mingwX64())) {
        val source = when (target.name) {
            "macosArm64" -> "macos.m"
            "linuxX64" -> "linux.c"
            else -> "windows.cpp"
        }
        val flags = when (source) {
            "macos.m" -> listOf("-xobjective-c", "-fblocks", "-fobjc-arc", "-Wno-unguarded-availability-new") +
                if (hiddenMac) listOf("-DPINLEAF_HIDDEN_TEST=1") else emptyList()
            "linux.c" -> listOf("-xc", "-std=gnu11", "-fPIC", "-Werror=implicit-function-declaration") + gtkFlags()
            else -> listOf("-fno-exceptions", "-fno-rtti", "-std=c++17")
        }
        if (source == "macos.m" && hiddenMac)
            target.compilations["test"].defaultSourceSet.kotlin.srcDir("src/hiddenMacTest/kotlin")
        val main = target.compilations["main"]
        main.defaultSourceSet.kotlin.srcDir("src/bridgeMain/kotlin")
        val bridge = main.cinterops.create("region") {
            definitionFile.set(bindings.resolve("region.def"))
            includeDirs(bindings)
            if (source == "macos.m" && hiddenMac) compilerOpts("-DPINLEAF_HIDDEN_TEST=1")
            extraOpts("-Xcompile-source", bindings.resolve(source).absolutePath)
            for (flag in flags + listOf("-O2", "-Wall", "-Wextra", "-Werror=return-type", "-ffunction-sections", "-fvisibility=hidden"))
                extraOpts("-Xsource-compiler-option", flag)
        }
        tasks.named(bridge.interopProcessingTaskName) {
            if (source == "macos.m") inputs.property("hiddenMac", hiddenMac)
            inputs.files(bindings.resolve("region.h"), bindings.resolve("events.h"), bindings.resolve(source))
        }
        if (target.name == "linuxX64") target.binaries.all {
            linkerOpts("-Wl,--allow-shlib-undefined", "-Wl,--as-needed", "-Wl,--gc-sections",
                "-L$linuxRoot/usr/lib/x86_64-linux-gnu", "-L$linuxRoot/usr/lib64", "-L$linuxRoot/usr/lib")
        }
    }
    sourceSets {
        commonMain.dependencies { api("io.github.hshevin:mark-one-kt:0.1.0-SNAPSHOT") }
        commonTest.dependencies { implementation(kotlin("test")) }
    }
}
