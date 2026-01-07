import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("kotlin-kapt")
    alias(libs.plugins.google.gms.google.services)
    id("com.onesignal.androidsdk.onesignal-gradle-plugin")
}

// Load secrets from secrets.properties (gitignored)
val secretsFile = rootProject.file("secrets.properties")
val secrets = Properties()
if (secretsFile.exists()) {
    secrets.load(secretsFile.inputStream())
}

android {
    namespace = "com.example.x"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.example.x"
        minSdk = 24
        targetSdk = 36
        versionCode = 314
        versionName = "3.14"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        
        // Cloudinary configuration (loaded from secrets.properties)
        buildConfigField("String", "CLOUDINARY_CLOUD_NAME", "\"${secrets.getProperty("CLOUDINARY_CLOUD_NAME", "")}\"")
        buildConfigField("String", "CLOUDINARY_API_KEY", "\"${secrets.getProperty("CLOUDINARY_API_KEY", "")}\"")
        buildConfigField("String", "CLOUDINARY_API_SECRET", "\"${secrets.getProperty("CLOUDINARY_API_SECRET", "")}\"")
        buildConfigField("String", "CLOUDINARY_UPLOAD_PRESET", "\"${secrets.getProperty("CLOUDINARY_UPLOAD_PRESET", "retrocam_unsigned")}\"")
        
        // OneSignal App ID (loaded from secrets.properties)
        buildConfigField("String", "ONESIGNAL_APP_ID", "\"${secrets.getProperty("ONESIGNAL_APP_ID", "")}\"")
        buildConfigField("String", "ONESIGNAL_REST_KEY", "\"${secrets.getProperty("ONESIGNAL_REST_KEY", "")}\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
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
    kotlinOptions {
        jvmTarget = "17"
    }

    // Enable viewBinding and buildConfig
    buildFeatures {
        viewBinding = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "META-INF/native-image/**"
            excludes += "META-INF/LICENSE.md"
            excludes += "META-INF/NOTICE.md"
        }
    }

}

dependencies {
    // Core
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.appcompat:appcompat:1.6.1")

    // Material Components (keeps theme attributes like Theme.Material3 working)
    implementation("com.google.android.material:material:1.9.0")
    implementation("androidx.security:security-crypto:1.1.0")
    // Activity / Lifecycle
    implementation("androidx.activity:activity-ktx:1.7.2")

    // ConstraintLayout
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")

    // CardView (optional, used previously in templates)
    implementation("androidx.cardview:cardview:1.0.0")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")  // Pull-to-refresh
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("androidx.activity:activity-ktx:1.7.2")
    // Firebase BoM (keeps versions aligned)
    implementation(platform("com.google.firebase:firebase-bom:33.4.0"))

// Firebase KTX libs (no version when using the BOM)
    implementation("com.google.firebase:firebase-auth-ktx")
    implementation("com.google.firebase:firebase-firestore-ktx")
    implementation("com.google.firebase:firebase-database-ktx") // Added for Realtime Database
    implementation("com.google.firebase:firebase-storage-ktx")
    implementation("com.google.firebase:firebase-analytics-ktx")
    
    // OneSignal Push Notifications (replaces WorkManager polling)
    implementation("com.onesignal:OneSignal:[5.0.0, 5.99.99]")

    // Google Sign-In
    implementation("com.google.android.gms:play-services-auth:21.0.0")
    
    // Location Services for Geocoding
    implementation("com.google.android.gms:play-services-location:21.0.1")
    
    // Coroutines + Play Services integration (for await())
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.7.3")
    
    // Lottie for animated icons
    implementation("com.airbnb.android:lottie:6.3.0")

    // Testing
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.5.1")
    
    // Coroutines for async operations
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.7.0")
    
    // Glide for image loading
    implementation("com.github.bumptech.glide:glide:4.16.0")
    
    // CircleImageView for circular profile pictures
    implementation("de.hdodenhof:circleimageview:3.1.0")
    
    // uCrop for image cropping
    implementation("com.github.yalantis:ucrop:2.2.8")
    
    // Room for local caching
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    kapt("androidx.room:room-compiler:2.6.1")
    
    // Cloudinary for image hosting (replaces Firebase Storage Base64)
    implementation("com.cloudinary:cloudinary-android:2.5.0")
}
