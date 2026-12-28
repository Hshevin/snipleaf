plugins { kotlin("multiplatform") }

val sysroot = providers.gradleProperty("linuxSysroot").map { file(it).absolutePath }.orElse("").get()
kotlin {
    for (target in listOf(macosArm64(), linuxX64(), mingwX64())) {
        target.binaries.executable {
            baseName = "region-consumer"
            entryPoint = "consumer.main"
            if (target.name == "linuxX64") linkerOpts("-Wl,--allow-shlib-undefined", "-Wl,--as-needed", "-Wl,--gc-sections",
                "-L$sysroot/usr/lib/x86_64-linux-gnu", "-L$sysroot/usr/lib64", "-L$sysroot/usr/lib")
        }
    }
    sourceSets {
        commonMain.dependencies { implementation("io.github.hshevin:pinleaf-core:0.2.0") }
    }
}
