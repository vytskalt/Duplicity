# Duplicity

<img height="1000" alt="Before: Play Integrity doesn't pass. After: passes" src="https://github.com/user-attachments/assets/a7f03ca4-55ea-4d6f-a917-707fec474b49" />

This is a proof-of-concept bypass for the Play Integrity API for uncertified AOSP operating systems like GrapheneOS.

Most other Play Integrity bypasses depend on brittle system-level spoofing methods and leaked TEE keys, which is easily detected and blocked by Google when used at scale.

Duplicity works differently. It does not require any leaked keys or system changes, and is essentially [undetectable](#detectability) by Google. The trick is to relay integrity requests to a genuine device running the stock OS with a locked bootloader that has been rooted with an exploit.

> [!NOTE]
> The purpose of this project is to highlight the uselessness of Play Integrity. It claims to be about security, but in reality its more of a way for Google to harm alternate OSes trying to compete with them. The long-term solution for this problem is through [legal action].

- [How it works](#how-it-works)
- [Project structure](#project-structure)
- [App compatibility](#app-compatibility)
- [Requirements](#requirements)
- [Setup](#setup)
- [Detectability](#detectability)
- [Building](#building)
- [Credits](#credits)

## How it works

Play Integrity is [marketed](https://developer.android.com/google/play/integrity/overview) to Android app developers as an "essential" way to "prevent abuse and unauthorized access, fight fraud, combat cheating, and protect users from attacks."

Before doing something sensitive, the app uses the Play Integrity SDK to request an "integrity token" for that specific action, and sends it along to the app's server. Sample client pseudocode:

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

  if (!verdict.levels.includes('MEETS_STRONG_INTEGRITY') {
    return denyRequest({ message: '🖕' };
  }

  return processAction(action);
}
```

There are [3 tiers]https://developer.android.com/google/play/integrity/verdicts#device-integrity-field) of integrity verdicts:
- `MEETS_BASIC_INTEGRITY`: app has correct  signature, OS may be uncertified. GrapheneOS already passes this.
- `MEETS_DEVICE_INTEGRITY`: device is on a certified OS
- `MEETS_STRONG_INTEGRITY`: device is on a certified OS with a security patch level within the past year

On Android 13+, aside from a bunch of heuristics, meeting `DEVICE` and `STRONG` integrity requires a hardware attestation proof the device is running a stock OS with a locked bootloader.

Current community fixes rely on leaked TEE keys for hardware attestation and spoofing to workaround other checks. These approaches are a dead end. Google can clearly see thousands of devices using the same attestation private key and frequently blacklists them. Google also sends an overwhelming amount of device data and can update their heuristics at any point to block any bypass attempts at a large scale.

Duplicity doesn't try to spoof a certified device. It already runs on a certified device. This is possible because hardware attestation only proves that the device *booted* a certified OS, not that it wasn't compromised after that fact. If you gain root access on a certified device at runtime, it's game over for Google. You can mint valid integrity tokens and hardware attestation proofs for any application you want.

Fortunately, most OEM devices are running ancient versions of Android with plenty of security vulnerabilities! `DEVICE` integrity (what most apps check for) also passes on devices with 10 years of missing security patches.

## Project structure

- `server`: server exposing a HTTP REST API for minting Play Integrity tokens for any app (runs on rooted device)
- `app`: app that listens for Play Integrity requests from other apps and forwards them to the server
- `patches` & `extensions`: [Morphe](https://morphe.software/) patches for apps to redirect integrity requests to the Duplicity app instead of Play Store
- `client`: REST API docs and basic TypeScript client. Use it for app automations and such
- `apk-verifier[-cli]`: tool to verify the signature and Play Store stamp of an .apk to ensure it hasn't been tampered with before patching

## App compatibility

| App                                                                                                              | Works on GOS?        | Works without Play Services? | Notes                                                  |
|------------------------------------------------------------------------------------------------------------------|----------------------|------------------------------|--------------------------------------------------------|
| [McDonald's](https://play.google.com/store/apps/details?id=com.mcdonalds.mobileapp)                              | ✅ YES               | ✅ YES                       | Additional patches to remove main profile requirement. |
| [Volkswagen](https://play.google.com/store/apps/details?id=com.volkswagen.weconnect)                             | ✅ YES               | ✅ YES                       | -                                                      |
| [Authy](https://play.google.com/store/apps/details?id=com.authy.authy)                                           | ✅ YES               | ✅ YES                       | -                                                      |
| [Google Pay / Google Wallet](https://play.google.com/store/apps/details?id=com.google.android.apps.walletnfcrel) | ❌ NOT YET           | -                            | -                                                      |
| Any other app                                                                                                    | ❓ Probably (try it) | -                            | -                                                      |

## Requirements

You need a dedicated device that will be used for generating integrity tokens. It needs to be on the stock OS with a locked bootloader. For STRONG integrity, the device needs a security patch level of anything within the last 12 months.

Then you need to get root on this device. It can be through an exploit, or some [hardware wizardry](https://bsky.app/profile/retr0.id/post/3mlg4c3am4c27).

## Setup

https://github.com/user-attachments/assets/5b300742-b88c-4d9a-b416-b3568f888803

## Detectability

WIP

## Building

WIP

## Credits

WIP
