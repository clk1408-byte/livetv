# Live TV

A personal live TV player for free news channels from Canada, the US, the UK and France.
It loads public playlists (iptv-org, Free-TV) when it opens, checks which links work, and plays HLS streams with hls.js.
Installable as an app (PWA). No accounts, no tracking: favourites and settings stay on each device.

## Android TV app

`android/` is a small Android TV app that opens this page in TV mode (`?tv=1`): full-screen video,
▲▼ change channel, OK or ◀ opens the channel guide, ▶ opens the channel menu, Back closes things.
GitHub Actions builds it into `tv/LiveTV.apk` whenever `android/` changes. Install it on the TV over ADB:

    adb install -r LiveTV.apk

The web page is loaded live from GitHub Pages, so changes to `index.html` reach the TV without reinstalling.
`android/livetv-sideload.p12` is a throwaway signing key for personal sideloading (password `livetv-sideload`).
