# Maps Adblock

Xposed module (Vector / LSPosed) that removes ads from Google Maps (`com.google.android.apps.maps`):

| Filter | How |
|---|---|
| Promoted pins (square ad pins on the map, and their "Square pins are ads" tip) | The client parameter lookup answers the `PROMOTED_PLACES` group as if the server had not sent it, so Maps keeps promoted pins off and never requests them. |
| Sponsored search results | Rows in the search results list that the server marks as sponsored (visual element 239189) or whose place has an ad label are dropped before the list is built. |
| Place sheet ad | The "Sponsored · By ..." line and its "About this ad" menu are left out of place sheets. |

The ad code paths are found at runtime with [DexKit](https://github.com/LuckyPray/DexKit), from anchors that survive obfuscation (strings, enum names, a resource id), the same anchors as the Morphe patches in `markvoronin354/google-maps-morphe`. Results are cached per Maps version, so the scan only runs on the first launch after a Maps update (a few seconds). Each filter installs on its own: one that no longer matches is skipped and logged, the others keep working. Works on stock Maps with Google Play services, no MicroG needed.

Tested target: Maps 26.48.00.1027729593.

## Install

1. Download `GMapsAdblock.apk` from the `latest` release. Builds from v0.2.1 on share one signing key (signing/release.jks), so updates install over each other. Uninstall once if you have an older build.
2. Enable the module in Vector, scoped to Google Maps.
3. Force-stop Maps and open it. If promoted pins are still cached, clear Maps' cache once.

## Logs

Everything is logged in Vector's module log with the prefix `GMapsAdblock:`, including which filters are active (`filters active: [...]`) and which targets could not be found.

Inspired by [hxreborn/playstore-adblock](https://github.com/hxreborn/playstore-adblock).
