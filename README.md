# Muse: outfit finder (Android)

Add outfit inspiration photos. Muse works out the look, splits it into pieces, and shows real products from shops that deliver to Portugal, with your sizes and fit notes alongside.

## How it works

1. **Your photos go to Claude through OpenRouter.** It describes the look and writes a shopping search for each piece.
2. **Each piece is searched on Google Shopping Portugal** through SerpApi, which returns real products with photos, prices and shop names.
3. **Tapping a product** finds the shop's own page for it and opens it in your browser. If that lookup fails, it opens Google's product page, which lists the shops.

The app calls OpenRouter and SerpApi directly from your phone. There's no server. Your keys, sizes, looks and saved pieces stay on the device.

## Install

Every push to `main` builds the app with GitHub Actions.

- **APK:** the newest release on the repo's Releases page (`app-release.apk`), or `muse.apk` on the `builds` branch.
- **Build log:** `build.log` and `status.txt` on the `builds` branch.

After installing, open **Sizes** and paste your **OpenRouter key** and **SerpApi key** at the bottom.

## What it costs

- **SerpApi:** the free plan gives 250 searches a month. One look uses one search per piece (3 to 6). Opening a product uses one more, the first time only. Reopening a saved look costs nothing. **Secondhand** and **Edit search** use new searches for those pieces.
- **OpenRouter:** one request per look, a few cents at most.

## Settings

All of these are in **Sizes**:

- **Sizes:** tops, bottoms, jeans, dresses and shoes.
- **Shopping for:** women's, men's or any.
- **Fit notes by brand:** shown on matching shops' products.
- **Default budget.**
- **Model (optional):** any OpenRouter model that accepts images. The default is `anthropic/claude-sonnet-5.5`.

## Files

- `app/src/main/assets/index.html`: the whole interface and the OpenRouter and SerpApi calls
- `app/src/main/java/app/muse/MainActivity.kt`: the Android shell (WebView, photo picker, native web requests, back button)
- `.github/workflows/build.yml`: builds and publishes the APK
