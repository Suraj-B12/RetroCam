# RetroCam 📸

An instant photo app that actually does what vintage cameras used to — captures moments, slaps a nostalgic filter on them, and lets you share them with people who get it.

## What it does

**Camera & Gallery** — Shoot directly or pull from gallery. Either way, everything gets cropped to that classic 3:4 polaroid ratio.

**10 Filters** — Vintage, B&W, Sepia, Warm, Cool, Faded, Sunset, Noir, Retro Pop, Dreamy. No fancy AI stuff, just good old ColorMatrix transforms.

**Captions & Dates** — Add your own text, get auto date stamps like the old cameras used to do.

**Social Feed** — An explore tab where you can scroll through what others are posting. Likes, profile pics, the usual.

**Push Notifications** — Get notified when someone posts something new. Uses OneSignal so it actually works.

## Stack

- Kotlin
- Firebase (Auth, Realtime Database)
- Cloudinary for image hosting
- OneSignal for push notifications  
- Glide, uCrop, Room
- Material 3

Min SDK 24, Target 36.

## Setup

1. Clone this
2. Create `secrets.properties` in root with:
```
CLOUDINARY_CLOUD_NAME=your_cloud
CLOUDINARY_API_KEY=your_key
CLOUDINARY_API_SECRET=your_secret
CLOUDINARY_UPLOAD_PRESET=your_preset
ONESIGNAL_APP_ID=your_app_id
ONESIGNAL_REST_KEY=your_rest_key
```
3. Add your `google-services.json` in `/app`
4. Build: `./gradlew assembleDebug`

## Structure

```
app/src/main/java/com/example/x/
├── SplashActivity.kt       # Lottie animation on launch
├── MainActivity.kt         # Landing + stories carousel
├── LoginActivity.kt        # Firebase Auth
├── SignupActivity.kt       # New users
├── DashboardActivity.kt    # Main hub after login
├── PolaroidActivity.kt     # Where the magic happens
├── ExploreActivity.kt      # Social feed
├── CloudinaryManager.kt    # Image uploads
├── SocialManager.kt        # Firebase social stuff
├── OneSignalService.kt     # Notification handling
└── CredentialsStore.kt     # Encrypted local storage
```

## Why Cloudinary over Firebase Storage?

Firebase Storage + Base64 was getting slow and expensive. Cloudinary handles transformations on their end, has a solid CDN, and the free tier is surprisingly generous.

## Why OneSignal?

FCM is fine but OneSignal makes segmentation and debugging way easier. Plus player ID targeting just works.

---

Built because every photo app tries too hard. Sometimes you just want a polaroid.
