<p align="center"><a href="README.md">Русский</a> · <strong>English</strong></p>

![FoxNet VPN for Android — disconnected, live speed chart and the #MG7A theme](docs/foxnet.webp)

<p align="center">
  <a href="https://github.com/NFX-boop/FoxNet-VPN/releases/latest"><img src="docs/android-en.svg" width="43%" alt="Download APK for Android"></a>
  &nbsp;
  <picture><img src="docs/windows-en.svg" width="43%" alt="Windows version unavailable"></picture>
</p>

**FoxNet VPN** is an open-source VPN client for Android 8.0 and later. Route traffic from all apps or just the ones you choose. You need an access token to sign in. Your token determines which servers appear in the list.

## Connect for the first time

1. **Install the APK** from **Assets** in the [latest release](https://github.com/NFX-boop/FoxNet-VPN/releases/latest). Choose `arm64-v8a.apk` for most phones or `armeabi-v7a.apk` for 32-bit ARM devices.
2. **Add your token.** Paste it and tap **Login**, or tap **Scan** to read a QR code. If the code is already on your phone, tap **Choose image**.
3. **Connect.** Leave **Auto** selected or pick a server from the list. Tap the fox and approve the Android VPN request.

To replace a token, open **Settings → Update token**.

## What’s new in [1.2.2](https://github.com/NFX-boop/FoxNet-VPN/releases/tag/v1.2.2)

- **Tokens.** FoxNet supports a new token format. Your existing token still works.
- **Speed chart.** The solid line shows download speed and the dashed line shows upload speed. Recent readings stay in memory when you switch apps. A gap in the line marks a pause longer than three seconds.
- **Themes.** Choose from 12 new colour schemes alongside the classic theme. In `#MG7A`, a banana replaces the fox on the connect button.

![FoxNet colour schemes in the order they appear in the app](docs/palettes.svg)

To switch themes, open **Settings → Additional settings → Interface → Color scheme**.

## Everyday controls

| Feature | How it works |
| --- | --- |
| Servers | The list shows latency in ms. Press and hold a server to add or remove the crown. You can mark one favourite. |
| Apps | Open **Tunneling settings** to route only selected apps through the VPN or exclude specific apps. |
| Network changes | If you lose your connection, **Auto** can try another server. If you picked one manually, FoxNet retries that server. |
| DNS | Enter an IPv4 address in **Additional settings** and reconnect. Turn off custom DNS to use the VPN server’s DNS again. |
| Quick access | On Android 13 or later, select **Add to quick settings** under **Additional settings** to toggle the VPN without opening the app. |
| New phone | Open **Settings backups**. Backups exclude tokens and server lists. Add your token separately on the new device. |

## Updates

In the APK version, open **Settings → Additional settings → Check for updates**. You can also enable automatic checks or skip an individual release. Disconnect the VPN before installing an update.

<details>
<summary>Earlier releases and file formats</summary>

- [1.2.1](https://github.com/NFX-boop/FoxNet-VPN/releases/tag/v1.2.1) improved reconnection when switching between Wi-Fi and mobile data, refined automatic selection, added favourites and fixed issues with the server list and custom DNS.
- [1.1.2](https://github.com/NFX-boop/FoxNet-VPN/releases/tag/v1.1.2) added QR sign-in and token replacement using the camera or gallery, and improved per-app routing rules.

For manual installation, use a FOSS APK. These builds omit Google Play Services and Firebase. The `.aab` bundle is for Google Play distribution.

</details>

---

[All releases](https://github.com/NFX-boop/FoxNet-VPN/releases) · [1.2.2 source](https://github.com/NFX-boop/FoxNet-VPN/tree/v1.2.2) · [GPL-3.0](LICENSE)
