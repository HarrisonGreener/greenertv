
## Pass 3 (2026-12-21) - from the Fire-Tools community list
Undo any one with: adb shell pm enable <package>

- com.amazon.aca
- com.amazon.alta.h2clientservice
- com.amazon.client.metrics.api
- com.amazon.connectivitydiag
- com.amazon.logan
- com.amazon.ods.kindleconnect
- com.amazon.tahoe
- com.amazon.tv.ottssocompanionapp
- com.amazon.sharingservice.android.client.proxy
- com.android.bookmarkprovider
- com.android.carrierconfig
- com.android.dreams.basic
- com.android.protips
- com.android.providers.partnerbookmarks


## Pass 4 (2026-12-21)
- org.videolan.vlc uninstalled (reinstall from the Appstore if wanted)
- com.amazon.tahoe (Amazon Kids), com.amazon.comms.remotecalldisplay (MD Comms, Alexa calls on TV), com.amazon.ceviche removed for this user. Undo: adb shell cmd package install-existing <package>


## Pass 5, sponsored content (2026-12-21)
Disabled: com.amazon.csm.htmlruntime, com.amazon.ftv.screensaver, com.amazon.uxnotification, com.amazon.tv.notificationcenter, com.amazon.tv.easyupgrade, com.amazon.tifobserver, com.amazon.neo.minerva, com.amazon.neo.minerva.logcat, com.amazon.prism.android.service, com.amazon.spiderpork
Undo: adb shell pm enable <package>

Re-enabled com.amazon.gamehub: it is the Luna app on Fire TV (Luna tile).

