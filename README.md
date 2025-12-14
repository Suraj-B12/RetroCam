# RetroCam

A retro-style instant photography app for Android that transforms your photos into vintage Polaroid-style prints with authentic filters and effects.

## Features

### Core Functionality
- **Instant Camera** - Capture photos directly with the in-app camera
- **Gallery Import** - Convert existing photos from your gallery
- **Image Cropping** - Crop images to perfect 3:4 polaroid aspect ratio before processing
- **Retro Filters** - Apply 10 authentic vintage filters (Vintage, B&W, Sepia, Warm, Cool, Faded, Sunset, Noir, Retro Pop, Dreamy)
- **Custom Captions** - Add personal notes to your polaroids
- **Date Stamps** - Automatic date stamps in classic format

### Social Features
- **Explore Feed** - Browse and discover polaroids shared by the community
- **Profile Pictures** - Circular cropped profile pictures with Firebase sync
- **Like System** - Engage with posts from other users
- **Real-time Updates** - Firebase Realtime Database for instant synchronization

### User Experience
- **One-time Onboarding** - Guided walkthrough for new users
- **Full Screen Mode** - Immersive experience without system bars
- **Dark Theme** - Eye-friendly dark interface throughout
- **Smooth Animations** - Polished transitions and micro-interactions

## Tech Stack

- **Language**: Kotlin
- **Minimum SDK**: 24 (Android 7.0)
- **Target SDK**: 34 (Android 14)
- **Architecture**: Single Activity with Fragments
- **Backend**: Firebase (Authentication, Realtime Database)
- **Image Processing**: Custom bitmap manipulation with ColorMatrix filters
- **Image Cropping**: uCrop library
- **UI Components**: Material Design 3

## Project Structure

```
app/src/main/java/com/example/x/
├── SplashActivity.kt       # Animated splash screen
├── MainActivity.kt         # Landing page with stories carousel
├── LoginActivity.kt        # User authentication
├── SignupActivity.kt       # New user registration
├── DashboardActivity.kt    # Main navigation hub
├── PolaroidActivity.kt     # Photo processing and filters
├── ExploreActivity.kt      # Social feed
├── GalleryFragment.kt      # Photo gallery
├── MessagesFragment.kt     # Upload and explore options
├── SocialManager.kt        # Firebase social operations
├── CredentialsStore.kt     # Secure local storage
└── AnalyticsManager.kt     # Usage tracking
```

## Dependencies

- Firebase Auth & Realtime Database
- Glide for image loading
- CircleImageView for profile pictures
- uCrop for image cropping
- Material Components

## Build

```bash
./gradlew assembleDebug
```

## License

This project is proprietary software. All rights reserved.

---

Developed with attention to detail and a passion for vintage photography aesthetics.
