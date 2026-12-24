plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.mrunited.gmailpisu"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.mrunited.gmailpisu"
        minSdk = 26
        targetSdk = 34
        versionCode = 4
        versionName = "1.1.0"
    }

    // Dua aplikasi berdampingan di HP yang sama, seperti Musepisu 1 & 2:
    // package berbeda = data akun terpisah sendiri-sendiri.
    // Semua kode (termasuk format backup di data/Crypto.kt) ada di
    // src/main dan dipakai bersama kedua flavor, jadi file backup
    // Gmailpisu 1 bisa diimport ke Gmailpisu 2 dan sebaliknya,
    // juga ke desktop. Flavor 2 hanya beda package, nama, dan ikon.
    flavorDimensions += "app"
    productFlavors {
        create("gmailpisu") {
            dimension = "app"
            applicationId = "com.mrunited.gmailpisu"
        }
        create("gmailpisu2") {
            dimension = "app"
            applicationId = "com.mrunited.gmailpisu2"
        }
    }

    buildTypes {
        release {
            // Minify dimatikan: Angus Mail menemukan provider IMAP/SMTP
            // lewat META-INF/services + refleksi; R8 berisiko membuangnya
            // dan aplikasi gagal login. Ukuran sedikit lebih besar,
            // jauh lebih aman untuk pemakaian pribadi.
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    composeOptions { kotlinCompilerExtensionVersion = "1.5.14" }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        resources.pickFirsts += "META-INF/LICENSE.md"
        resources.pickFirsts += "META-INF/NOTICE.md"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    // Ikon Material inti saja (bukan extended) supaya APK tetap ringan.
    implementation("androidx.compose.material:material-icons-core")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // Angus Mail: implementasi Jakarta Mail (IMAP/SMTP), lisensi EPL-2.0,
    // jalan di Android API 19+. Login App Password, bukan OAuth.
    // org.eclipse.angus:jakarta.mail sudah berisi API + implementasi;
    // jangan tambah jakarta.mail-api terpisah (duplicate class).
    implementation("org.eclipse.angus:jakarta.mail:2.0.5")
    implementation("jakarta.activation:jakarta.activation-api:2.1.3")
    implementation("org.eclipse.angus:angus-activation:2.0.3")
}
