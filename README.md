# booruscroll
A social-media like experience for browsing booru-like sites.


An Android app that turns booru sites into a feed. It learns from your favorites, the artists and tags you follow, and what you scroll past.

- **Sites:** Danbooru, Gelbooru, Safebooru and e621, each with its own feed. Switch between them in the menu at the top left.
- **Accounts:** Gelbooru needs one, Danbooru and e621 work better with one, and Safebooru doesn't use any. You log in inside the app: it fills in the site's own login page for you and doesn't save your password. Your login and what the feed learns stay on your phone.
- **Favorites:** hearts are saved to your account on the site. On Safebooru they are kept in the app.
- **Filters:** choose the ratings to show, mute tags, and use the blacklist of your account.

It isn't made by or connected to any of these sites.

## Build it

You need JDK 17 and the Android SDK (platform 35). The app runs on Android 10 and later.

```
./gradlew assembleRelease
```

The APK ends up in `app/build/outputs/apk/release/`. It is signed with your computer's debug key.

Builds from here don't update themselves. To change that, make a file `publish.properties` next to `settings.gradle.kts` with `updates=` and the address of a folder that has a `latest.json` and the APKs (see `Releases.java`). `keystore=`, `password=` and `alias=` in the same file set the signing key.
