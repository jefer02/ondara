plugins {
    id("ondara.android.library")
    id("ondara.hilt")
}

android {
    ndkVersion = "30.0.16248370"

    defaultConfig {
        ndk {
            abiFilters += setOf("arm64-v8a", "armeabi-v7a", "x86_64")
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.31.6"
        }
    }
}

dependencies {
    api(project(":core:usbaudio"))
}
