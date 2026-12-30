plugins { kotlin("multiplatform") }

group = "io.github.hshevin"
version = "0.4.1"

val bindings = file("src/nativeInterop/cinterop")
val linuxRoot = providers.gradleProperty("linuxSysroot").orNull?.let { file(it).absolutePath }.orEmpty()
val windowsResources = providers.gradleProperty("windowsResources").orNull?.let { file(it) }

fun gtkFlags(): List<String> {
    if (linuxRoot.isNotEmpty()) {
        val include = listOf("gtk-3.0", "glib-2.0", "cairo", "pango-1.0", "harfbuzz", "gdk-pixbuf-2.0", "atk-1.0")
        return listOf("--sysroot=$linuxRoot", "-I$linuxRoot/usr/lib/x86_64-linux-gnu/glib-2.0/include") +
            include.map { "-I$linuxRoot/usr/include/$it" }
    }
    if (!System.getProperty("os.name").startsWith("Linux")) return emptyList()
    val flags = providers.exec { commandLine("pkg-config", "--cflags", "gtk+-3.0", "x11") }.standardOutput.asText.get()
    return listOf("--sysroot=/") + flags.trim().split(Regex("\\s+"))
}

// Compile the AppKit host with the installed SDK. Only the small C ABI enters cinterop.
fun appleHost(verify: Boolean): TaskProvider<Exec> {
    val task = if (verify) "compileAppKitTest" else "compileAppKit"
    return tasks.register<Exec>(task) {
        val obj = layout.buildDirectory.file("host/$task.o").get().asFile
        inputs.files(bindings.resolve("macos.m"), bindings.resolve("leaf.h"), bindings.resolve("events.h"), bindings.resolve("files.h"), bindings.resolve("menus.h"))
        if (verify) inputs.file(bindings.resolve("macos-test.h"))
        outputs.file(obj)
        doFirst { obj.parentFile.mkdirs() }
        commandLine("xcrun", "clang", "-c", "-arch", "arm64", "-mmacosx-version-min=14.0", "-O2",
            "-fobjc-arc", "-fblocks", "-Wall", "-Wextra", "-Werror=return-type",
            bindings.resolve("macos.m"), "-o", obj)
        if (verify) args("-DPINLEAF_VERIFY=1")
    }
}

val appKit = appleHost(false)
val appKitTest = appleHost(true)

kotlin {
    for (target in listOf(macosArm64(), linuxX64(), mingwX64())) {
        val linux = target.name == "linuxX64"
        val mac = target.name == "macosArm64"
        val main = target.compilations["main"]
        main.defaultSourceSet.kotlin.srcDir("src/bridgeMain/kotlin")
        val nativeSource = bindings.resolve(if (linux) "linux.c" else "windows.cpp")
        val bridge = main.cinterops.create("leaf") {
            definitionFile.set(bindings.resolve("leaf.def"))
            includeDirs(bindings)
            if (!mac) {
                extraOpts("-Xcompile-source", nativeSource.absolutePath)
                val flags = if (linux) listOf("-xc", "-std=gnu11", "-fPIC", "-Werror=implicit-function-declaration",
                    "-Wno-deprecated-declarations") + gtkFlags() else listOf("-fno-exceptions", "-fno-rtti", "-std=c++17")
                for (flag in flags + listOf("-O2", "-Wall", "-Wextra", "-Werror=return-type", "-ffunction-sections"))
                    extraOpts("-Xsource-compiler-option", flag)
            }
        }
        tasks.named(bridge.interopProcessingTaskName) {
            inputs.files(bindings.resolve("leaf.h"), bindings.resolve("events.h"), bindings.resolve("files.h"), bindings.resolve("menus.h"))
            if (!mac) inputs.file(nativeSource)
        }
        target.binaries.executable {
            baseName = "pinleaf"
            entryPoint = "pinleaf.main"
            if (target.name == "mingwX64") {
                linkerOpts("-Wl,--subsystem,windows")
                windowsResources?.let { linkerOpts(it.absolutePath); linkTaskProvider.configure { inputs.file(it) } }
            }
        }
        target.binaries.all {
            when {
                mac -> {
                    val compile = if (name.endsWith("Test")) appKitTest else appKit
                    val obj = compile.get().outputs.files.singleFile
                    linkTaskProvider.configure { dependsOn(compile); inputs.file(obj) }
                    linkerOpts(obj.absolutePath, "-framework", "ScreenCaptureKit",
                        "-framework", "Carbon", "-framework", "AppKit", "-framework", "UniformTypeIdentifiers")
                }
                linux -> linkerOpts("-Wl,--allow-shlib-undefined", "-Wl,--as-needed", "-Wl,--gc-sections",
                    "-L$linuxRoot/usr/lib/x86_64-linux-gnu", "-L$linuxRoot/usr/lib64", "-L$linuxRoot/usr/lib",
                    "-lX11", "-lgio-2.0")
                else -> linkerOpts("-lshell32", "-lshlwapi", "-ldwmapi", "-lwtsapi32")
            }
        }
    }
    sourceSets {
        commonMain.dependencies { implementation("io.github.hshevin:pinleaf-core:0.2.0") }
        commonTest.dependencies { implementation(kotlin("test")) }
    }
}
