import java.util.Locale

plugins {
    alias(libs.plugins.agp.app)
}

extensions.configure<com.android.build.api.dsl.ApplicationExtension> {
    ndkVersion = "29.0.13846066"
    defaultConfig {
        multiDexEnabled = true

    compileOptions {
         isCoreLibraryDesugaringEnabled = true
    }
        
        externalNativeBuild {
            cmake {
                arguments += "-DCORE_ROOT=${File(rootDir.absolutePath, "core/native") }"
                arguments += "-DEXTERNAL_ROOT=${File(rootDir.absolutePath, "core/external") }"
                arguments += "-DVERSION_CODE=${rootProject.extra["verCode"]}"
                arguments += "-DVERSION_NAME=${rootProject.extra["verName"]}"
            }
        }
    }

    buildFeatures {
        buildConfig = true
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    externalNativeBuild {
        cmake {
            path("src/main/jni/CMakeLists.txt")
            version = "3.31.6"
        }
    }

    packaging {
        dex {
            useLegacyPackaging = true
        }
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
    namespace = "top.nkbe.npatch.loader"
}

androidComponents.onVariants { variant ->
    val variantCapped = variant.name.replaceFirstChar { it.uppercase() }
    val variantLowered = variant.name.lowercase()
    val dexDirProvider = if (variant.buildType == "release") {
        layout.buildDirectory.dir("intermediates/dex/$variantLowered/minify${variantCapped}WithR8")
    } else {
        layout.buildDirectory.dir("intermediates/dex/$variantLowered/mergeDex$variantCapped")
    }

    val assetsDir = rootProject.layout.projectDirectory.dir("out/assets/${variant.name}/npatch").asFile
    val outDirLabel = rootProject.layout.projectDirectory.dir("out").asFile.path

    val copyDexTask = tasks.register<Copy>("copyDex$variantCapped") {
        dependsOn("assemble$variantCapped")
        doFirst {
            File(assetsDir, "loader.dex").delete()
            File(assetsDir, "loader.bin").delete()
        }
        from(dexDirProvider)
        rename("classes.dex", "loader.bin")
        into(assetsDir)
        val mergeJ$Task = tasks.register("mergeJ$variantCapped") {
            dependsOn(copyDexTask)
            val tmpDir = layout.buildDirectory.dir("tmp/lspatchMerged$variantCapped").get().asFile
            doLast {
                tmpDir.deleteRecursively()
                tmpDir.mkdirs()
                val loaderBin = File(assetsDir, "loader.bin")
                if (!loaderBin.exists()) error("Not found loader.bin")
                val jDex = rootProject.layout.projectDirectory.file("libs/j\$.dex").asFile
                if (!jDex.exists()) return@doLast

                val d8 = File(System.getenv("ANDROID_HOME"), "build-tools").listFiles()?.sortedByDescending { it.name }?.firstOrNull()?.resolve("d8") ?: error("Not found d8")
                val proc = ProcessBuilder(d8.absolutePath, "--merge", "--release", "--min-api", "24", "--output", tmpDir.absolutePath).apply {
                    command().add(loaderBin.absolutePath)
                    command().add(jDex.absolutePath)
                }.redirectErrorStream(true).start()

                proc.inputStream.bufferedReader().forEachLine { println(it) }
                if (proc.waitFor() != 0) error("d8 failed merge")
                val mergedClasses = File(tmpDir, "classes.dex")
                if (!mergedClasses.exists()) error("d8 not create classes.dex")
                loaderBin.delete()
                mergedClasses.copyTo(loaderBin, overwrite = true)
            }
        }
    }    

    val copySoTask = tasks.register<Copy>("copySo$variantCapped") {
        dependsOn("assemble$variantCapped")
        dependsOn("strip${variantCapped}DebugSymbols")
        doFirst {
            File(assetsDir, "so").deleteRecursively()
            File(assetsDir, "libnpatch.so").delete()
            File(assetsDir, "libnpatch.bin").delete()
        }
        from(
            fileTree(
                "dir" to layout.buildDirectory.dir("intermediates/stripped_native_libs/${variant.name}/strip${variantCapped}DebugSymbols/out/lib"),
                "include" to listOf("**/libnpatch.so")
            )
        )
        rename("libnpatch\\.so", "libnpatch.bin")
        into(File(assetsDir, "so"))
    }

    tasks.register("copy$variantCapped") {
        dependsOn(copySoTask)
        dependsOn(mergeJ$Task)

        doLast {
            println("Dex and so files have been copied to $outDirLabel")
        }
    }
}

dependencies {
    compileOnly("vector:stubs")
    implementation("vector:core")
    implementation("vector:bridge")
    implementation("vector:daemon-service")
    implementation("vector:legacy")
    implementation(projects.share.android)
    implementation(projects.share.java)
    implementation(npatch.hiddenapibypass)

    implementation(libs.gson)
    testImplementation("junit:junit:4.13.2")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")
}
