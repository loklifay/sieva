# Third-party components

The APK bundles the libraries below. The list follows the release runtime classpath
(`./gradlew :app:dependencies --configuration releaseRuntimeClasspath`); keep it, and the Open source
licenses screen in `LicensesScreen.kt`, in step with it when a dependency is added or removed.

## Distribution terms

Every component is under a permissive licence compatible with the GPL. None of them adds a condition to
distributing the APK beyond keeping its copyright notice and licence text, which the links below and the
in-app screen provide. The `engine` module depends on nothing but the Kotlin standard library and
kotlinx.coroutines.

## Apache License 2.0

<https://www.apache.org/licenses/LICENSE-2.0>

- AndroidX: Activity, Annotation, AppCompat, AppCompat resources, Arch Core, Autofill, Collection, Compose
  (Animation, Foundation, Material, Material 3, Runtime, UI), Concurrent, Core, Core SplashScreen,
  CursorAdapter, CustomView, DataStore, DrawerLayout, Emoji2, ExifInterface, Fragment, Graphics,
  Graphics Shapes, Hilt Lifecycle ViewModel (and its Compose artifact), Interpolator, Lifecycle, Loader,
  Navigation, NavigationEvent, ProfileInstaller, ResourceInspection annotation, SavedState, Startup, Tracing,
  VectorDrawable, VersionedParcelable, ViewPager, Window
- Dagger Hilt
- Kotlin standard library, kotlinx.coroutines, kotlinx.serialization, kotlinx.atomicfu
- JetBrains Compose Multiplatform and its Lifecycle and SavedState artifacts (pulled in by Coil and the
  icon set), JetBrains annotations
- Coil 3
- Accompanist Drawable Painter
- Okio
- Guava ListenableFuture
- JSpecify, JSR-305 annotations, javax.inject, jakarta.inject

## MIT and ISC

- Lucide icons (<https://lucide.dev/license>): ISC, with the icons derived from Feather under MIT.
  Packaged for Android by Composables as `icons-lucide-android` (MIT).
  The SVGs under `.github/icons` for this README are Lucide's too.

## Public domain

- Country flags in the language picker (`res/drawable-nodpi/flag_*.png`), from `flagcdn.com`, public
  domain as stated at <https://flagpedia.net/about>.
