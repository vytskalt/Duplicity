# Duplicity

<img height="1000" alt="Before: Play Integrity doesn't pass. After: passes" src="https://github.com/user-attachments/assets/a7f03ca4-55ea-4d6f-a917-707fec474b49" /><br><br>

Duplicity is a bypass toolkit for the Play Integrity API on uncertified AOSP operating systems like GrapheneOS.

Most other Play Integrity bypasses depend on brittle system-level spoofing methods and leaked TEE keys, which is easily detected and blocked by Google when used at scale.

Duplicity works differently. It does not require any leaked keys or system changes, and is essentially [undetectable](#detectability) by Google. The trick is to relay integrity requests to a genuine device running the stock OS with a locked bootloader that has been rooted with an exploit.

> [!NOTE]
> The purpose of this project is to highlight the uselessness of Play Integrity. It claims to be about security, but in reality its more of a way for Google to harm alternate OSes trying to compete with them. The long-term solution for this problem is through [legal action](https://grapheneos.social/@GrapheneOS/116550899908879585).

- [How it works](#how-it-works)
- [Project structure](#project-structure)
- [App compatibility](#app-compatibility)
- [Requirements](#requirements)
- [Setup](#setup)
- [Detectability](#detectability)
- [Building](#building)
- [Related projects](#related-projects)

## How it works

Play Integrity is [marketed](https://developer.android.com/google/play/integrity/overview) to Android app developers as an "essential" way to "prevent abuse and unauthorized access, fight fraud, combat cheating, and protect users from attacks."

Before doing something sensitive, an app can use the Play Integrity SDK to request an "integrity token" for that specific action, and send it along to the app's server. Sample client pseudocode:

```ts
const action = {
  type: 'send_money',
  to: 'Alice',
  amount: 69420
};

const requestHash: string = hash(action);
const integrityToken = await PlayIntegrity.requestToken(requestHash);

await sendAction(action, integrityToken);
```

The server exchanges the token with Google for an integrity verdict and verifies it before doing the action:

```ts
onRequest((action, integrityToken) => {
  const expectedHash: string = hash(action);

  const verdict = await exchangeToken(integrityToken, expectedHash);

  if (!verdict.tiers.includes('MEETS_STRONG_INTEGRITY') {
    return denyRequest({ message: '🖕' };
  }

  return processAction(action);
}
```

There are [3 tiers](https://developer.android.com/google/play/integrity/verdicts#device-integrity-field) of integrity verdicts:
- `MEETS_BASIC_INTEGRITY`: app has correct signature, OS may be uncertified. GrapheneOS already passes this.
- `MEETS_DEVICE_INTEGRITY`: device is on a certified OS
- `MEETS_STRONG_INTEGRITY`: device is on a certified OS with a security patch level within the past year

On Android 13+, aside from a bunch of heuristics, meeting `DEVICE` and `STRONG` integrity requires a hardware attestation proof the device is running a stock OS with a locked bootloader.

Current community fixes rely on leaked TEE keys for hardware attestation and system-level spoofing to workaround other checks. These approaches are a losing game. Google can clearly see thousands of devices using the same attestation private key and frequently blacklists them. Google also sends an overwhelming amount of device data and can update their heuristics at any point to block any bypass attempts at a larger scale.

Duplicity doesn't try to spoof a certified device. It already runs on a certified device. This is possible because hardware attestation only proves that the device *booted* a certified OS, not that it wasn't compromised after the fact. If you gain root access on a certified device at runtime, it's game over for Google. You can mint valid integrity tokens and hardware attestation proofs for any application you want. That's what Duplicity server does: it attaches to the target app using [frida](https://frida.re/), blocks any of its original code from running, and asks Play Store for an integrity token.

Fortunately, most OEM devices are running ancient versions of Android with plenty of security vulnerabilities so it's easy to root them. `DEVICE` integrity (what most apps check for) passes on devices with 10 years of missing security patches.

## Project structure

- [server/](https://github.com/vytskalt/Duplicity/tree/main/server): server exposing a HTTP REST API for minting Play Integrity tokens for any app (runs on rooted device)
- [app/](https://github.com/vytskalt/Duplicity/tree/main/app): app that listens for Play Integrity requests from other apps and forwards them to the server
- [patches/](https://github.com/vytskalt/Duplicity/tree/main/patches) & [extensions/](https://github.com/vytskalt/Duplicity/tree/main/extensions): [Morphe](https://morphe.software/) patches for apps to redirect integrity requests to the Duplicity app instead of Play Store
- [client/](https://github.com/vytskalt/Duplicity/tree/main/client): REST API docs and basic TypeScript client. Use it for automating app actions and such
- [apk-verifier](https://github.com/vytskalt/Duplicity/tree/main/apk-verifier) [\[-cli/\]](https://github.com/vytskalt/Duplicity/tree/main/apk-verifier-cli): tool to verify the signature and Play Store stamp of an apk to ensure it hasn't been tampered with before patching. Also available in the app.

## App compatibility

| App                                                                                                              | Works on GOS?        | Works without Play Services? | Notes                                                       |
|------------------------------------------------------------------------------------------------------------------|----------------------|------------------------------|-------------------------------------------------------------|
| [McDonald's](https://play.google.com/store/apps/details?id=com.mcdonalds.mobileapp)                              | ✅ YES               | ✅ YES                       | Additional patches to remove main profile requirement.      |
| [Volkswagen](https://play.google.com/store/apps/details?id=com.volkswagen.weconnect)                             | ✅ YES               | ✅ YES                       | -                                                           |
| [Authy](https://play.google.com/store/apps/details?id=com.authy.authy)                                           | ✅ YES               | ✅ YES                       | -                                                           |
| [Google Pay / Google Wallet](https://play.google.com/store/apps/details?id=com.google.android.apps.walletnfcrel) | ❌ NOT YET           | -                            | [See issue](https://github.com/vytskalt/Duplicity/issues/1) |
| Any other app                                                                                                    | ❓ Probably (try it) | -                            | -                                                           |

If you try an app that isn't yet explicitly supported, tell me whether it worked so I can document it.

## Requirements

You need a dedicated device that will be used for generating integrity tokens. It needs to be on the stock OS with a locked bootloader. For `STRONG` integrity, the device needs a security patch level of anything within the last 12 months. Check using the [Play Integrity API Checker](https://play.google.com/store/apps/details?id=gr.nikolasspyr.integritycheck) app.

Then you need to get root on this device. It can be through an [exploit](https://github.com/alex193a/Root-My-Pixel), or even some [hardware wizardry](https://bsky.app/profile/retr0.id/post/3mlg4c3am4c27). Any option is fine as long as you can make it leave minimal traces on the device and Play Integrity still passes after you obtained root (clear Play Store app data to ensure you get a fresh verdict).

The main things you should ensure:
- SELinux must be enforcing. It's fine to disable it temporarily and apply some exemptions for Duplicity but you need to enable it again later!
- There are no system-wide `su` binaries. Don't install KernelSU or anything like that. You only need root in `adb shell`.

An abliterated DeepSeek model can happily set this up for you, just give it `adb shell`.

> [!WARNING]
> But make sure you do not put any sensitive data on this device. Rooting will destroy its security!

## Setup

Quickstart walkthrough:

https://github.com/user-attachments/assets/5b300742-b88c-4d9a-b416-b3568f888803

### Server

- Set Play Store battery optimization to unrestricted (this makes the server work while the device is off)
- Download `duplicity-server.tar.gz` and push it to `/data/local/tmp`
- Extract it, and rename the `duplicity` directory to something unguessable. This is important for stealth, apps can check for the existence of specific file names in `/data/local/tmp`, but not list the directory.
- As root, start the server with `./start`
- To run in background, run `./start --bg` and then you can quit adb shell

### App

- Install `duplicity.apk` from releases on the phone you want to bypass Play Integrity on
- Configure the app to connect to the server on the rooted device with the generated auth key. Tailscale is a convenient way to get a direct connection to it
- Install [Morphe manager](https://morphe.software/) and add the Duplicity source
- Select any app you want to patch in Morphe and follow the instructions
- Run the app. Make sure the original app is also installed on the device running the server!

Don't expect it to work the first time, you'll likely need to apply some SELinux exemptions to make the server work depending on the device.

For not yet explicitly supported apps:
- Download apk of the app you want
- Verify it's untampered in the Duplicity settings
- Enable `Expert mode` in Morphe settings
- Select the apk and enable the `Duplicity universal patch`
- Run the app

## Detectability

This approach of relaying integrity requests to a genuine device is essentially undetectable. However that doesn't mean Duplicity is undetectable, there might be some heuristics Google could use to detect it if they really wanted to, but all of them can be fixed over time. I'm not aware of any possible ways Google could do it with the permissions that Play Services has over the device, but prove me wrong!

## Building

The Nix development shell in this repository provides the required Android SDK and NDK for building everything. Otherwise, you can download the SDK and NDK from [Android Studio](https://developer.android.com/studio). You'll also need node.

```shell
nix develop

./gradlew assembleDebug # build app
./gradlew buildAndroid # build patches
./gradlew apk-verifier-cli:build

cd server
make
```

## Related projects

I did not invent this bypass approach. Some related projects and research:

- https://github.com/DavidBuchanan314/keystork
- https://blog.quarkslab.com/bypassing-android-hardware-attestation.html
- https://github.com/microg/GmsCore/issues/2851

