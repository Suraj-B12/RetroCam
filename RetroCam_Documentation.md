# RetroCam - Complete Technical Documentation
## Version 3.14 | December 2024

---

# EXECUTIVE SUMMARY

RetroCam is a retro-style instant photography Android app that transforms photos into vintage Polaroid-style prints. Built with Kotlin and Firebase, it features real-time social sharing, image filters, and a polished dark-themed UI.

**Key Numbers:**
- 20+ Kotlin files
- 10 vintage filters
- Firebase Realtime Database backend
- Lazy loading with 10 posts per batch
- Full immersive mode UI

---

# ARCHITECTURE OVERVIEW

```
┌─────────────────────────────────────────────────────────────┐
│                      PRESENTATION LAYER                      │
│  SplashActivity → MainActivity → LoginActivity/SignupActivity│
│                          ↓                                   │
│                   DashboardActivity                          │
│         ┌────────────┼────────────┐                         │
│    GalleryFragment  MessagesFragment  ProfileFragment        │
│                          ↓                                   │
│              PolaroidActivity → ExploreActivity              │
└─────────────────────────────────────────────────────────────┘
                           ↓
┌─────────────────────────────────────────────────────────────┐
│                      BUSINESS LAYER                          │
│  SocialManager | CredentialsStore | AnalyticsManager         │
└─────────────────────────────────────────────────────────────┘
                           ↓
┌─────────────────────────────────────────────────────────────┐
│                      DATA LAYER                              │
│       Firebase Auth | Firebase Realtime Database             │
└─────────────────────────────────────────────────────────────┘
```

---

# COMPONENT BREAKDOWN

## 1. SPLASH SCREEN (SplashActivity.kt)

**Purpose:** Entry point with animated loading bar and zoom transition.

**How it works:**
1. Shows app logo with progress bar animation (1.2 seconds)
2. After loading, zooms the title container to fill screen
3. Fades overlay and navigates to MainActivity

**Full Screen:** Uses WindowInsetsControllerCompat to hide system bars.

---

## 2. MAIN ACTIVITY (MainActivity.kt)

**Purpose:** Landing page with stories carousel and login/signup buttons.

**Features:**
- Horizontal stories carousel with auto-advance (7 seconds each)
- "Continue" button → checks if user is remembered → LoadingActivity or LoginActivity
- "New Here" button → SignupActivity
- Stories tell the history of Polaroid photography

---

## 3. AUTHENTICATION FLOW

### LoginActivity.kt
- Email/password login via Firebase Auth
- Google Sign-In integration
- "Remember Me" checkbox saves credentials locally

### SignupActivity.kt → SignupUsernameActivity.kt → SignupTermsActivity.kt
- Creates Firebase Auth account
- Collects unique username (validated in Firestore)
- Shows Terms of Service
- Navigates to OnboardingActivity for new users

### OnboardingActivity.kt
- 3-slide ViewPager2 walkthrough (Filters, Upload, Explore)
- One-time display (flag saved in CredentialsStore)

---

## 4. DASHBOARD (DashboardActivity.kt)

**Purpose:** Main navigation hub with bottom nav bar.

**Structure:**
- Camera button → launches camera, crops image (3:4 ratio), then PolaroidActivity
- ViewPager2 with 3 fragments: Gallery, Messages, Profile
- Settings menu → Change Profile Picture, Refresh Cache, Log Out

**Camera Flow:**
Camera → takePictureLauncher → startPhotoCrop (uCrop 3:4) → PolaroidActivity

---

## 5. FRAGMENTS

### GalleryFragment.kt
- Displays local device photos in grid
- Multi-select mode for batch operations
- Uses MediaStore to query images

### MessagesFragment.kt
- "Upload" card → picks gallery image → crops → PolaroidActivity
- "Explore" card → opens ExploreActivity

### ProfileFragment.kt
- Shows user info (username, email)
- Profile picture display

---

## 6. POLAROID PROCESSING (PolaroidActivity.kt)

**Purpose:** Core feature - applies retro filters and creates Polaroid frame.

**10 Available Filters:**
1. Original - No filter
2. Vintage - Warm sepia tones
3. B&W - Classic black and white
4. Sepia - Brown-tinted vintage
5. Warm - Orange/yellow boost
6. Cool - Blue tint
7. Faded - Washed out colors
8. Sunset - Golden hour look
9. Noir - High contrast B&W
10. Retro Pop - Saturated colors
11. Dreamy - Soft pink haze

**Filter Implementation:** Uses ColorMatrix with 5x4 float arrays to transform colors mathematically.

**Polaroid Frame:**
- White border around image
- "retro cam" caption at bottom
- Date stamp (dd/MM/yyyy format)

---

## 7. SOCIAL FEATURES

### ExploreActivity.kt
**Purpose:** Social feed showing all user posts.

**Lazy Loading Implementation:**
- PAGE_SIZE = 10 posts per batch
- Scroll listener detects when user is near bottom (within 3 items)
- loadMorePosts() adds next batch
- Prevents duplicate loading with isLoadingMore flag

**Features:**
- Filter tabs: "All" / "Mine"
- Like button with star icon
- Delete button (own posts only)
- Time display: "Just now", "Xm ago", "Xh ago", or IST date

### SocialManager.kt
**Purpose:** Singleton handling all Firebase social operations.

**Key Functions:**
- uploadPost() - Compresses image, uploads to Firebase with progress
- toggleLike() - Like/unlike toggle with optimistic UI
- hasLiked() - Checks if current user liked post
- deletePost() - Removes post from database
- loadUserProfilePicture() - Fetches and caches profile pictures
- clearCache() - Clears local cache for refresh

**Post Data in Firebase:**
- postId, userId, username
- imageData (Base64), profilePicture (Base64)
- likes count, likedBy array
- createdAt (timestamp), createdAtIST (formatted)
- appVersion (e.g., "3.14")

---

## 8. DATA MANAGEMENT

### CredentialsStore.kt
**Purpose:** Secure local storage using EncryptedSharedPreferences.

**Stored Data:**
- Email, password (encrypted)
- Username
- Remember me flag
- Terms accepted flag
- Onboarding completed flag
- Profile picture (Base64)

### AnalyticsManager.kt
**Purpose:** Tracks user actions via Firebase Analytics.
- Screen views, post uploads, camera usage, filter selections

---

## 9. BASE CLASSES

### BaseActivity.kt
**Purpose:** Parent class providing full screen immersive mode.

- Hides status bar and navigation bar
- hideKeyboard() utility function
- All auth activities extend this

---

## 10. IMAGE PROCESSING

### uCrop Integration
- Library: com.github.yalantis:ucrop:2.2.8
- Profile pictures: 1:1 square crop
- Camera/Gallery: 3:4 Polaroid ratio

### Image Compression
- Target size: 700KB for posts, 200x200 for profile pictures
- JPEG quality adjusted dynamically
- Base64 encoding for Firebase storage

---

## 11. FIREBASE STRUCTURE

```
retrocam-33a01/
├── users/{userId}/
│   ├── username, email
│   ├── profilePicture (Base64)
│   └── profilePictureChanges (count)
│
├── social_posts/{postId}/
│   ├── postId, userId, username
│   ├── imageData, profilePicture
│   ├── likes, likedBy[]
│   ├── createdAt, createdAtIST
│   └── appVersion
│
└── usernames/{username} → {userId}
```

---

## 12. KEY TECHNICAL DECISIONS

| Decision | Reason |
|----------|--------|
| Base64 for images | Simpler than Firebase Storage, works offline |
| Lazy loading (10 posts) | Faster initial load, less data usage |
| EncryptedSharedPreferences | Secure credential storage |
| uCrop library | Professional crop UI |
| ValueEventListener | Real-time updates across devices |
| Singleton SocialManager | Centralized Firebase operations |
| Full screen theme | Immersive photography experience |

---

# QUICK REFERENCE FOR EXPLAINING

**App Flow:**
Splash → Main (stories) → Login/Signup → Dashboard → Camera/Upload → Crop → Polaroid filters → Save/Share → Explore

**Key Points to Mention:**
- "Posts load 10 at a time as you scroll - saves data and loads fast"
- "All images are Base64 encoded and stored directly in Firebase"
- "Profile pictures are cached locally and synced across devices"
- "Full screen mode hides system bars for immersive experience"
- "ColorMatrix applies mathematical transforms for vintage filters"

---

*RetroCam v3.14 - December 2024*
