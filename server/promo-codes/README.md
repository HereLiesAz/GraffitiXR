# Promo code server

Own GraffitiXR, get Stencil Artist free, and the reverse. A Cloudflare Worker
checks a Play Integrity token and hands out one Play promo code for the other app.

## API

~~~
POST /claim
{"app": "<caller package>", "device": "<ANDROID_ID>", "token": "<integrity token>"}
~~~

The app must request the token with
`requestHash = base64url(SHA-256(device))`, no padding.

| Status | Body | Meaning |
|---|---|---|
| 200 | `code`, `url` | Open `url` to redeem. Repeat calls return the same code. |
| 400 | `bad_request` | Missing or malformed field. |
| 403 | `not_eligible` | Not a licensed Play install on a real device. |
| 410 | `none_left` | Load more codes. |
| 502 | `unavailable` | Google could not be reached. Retry. |

## Set up

1. In Play Console, link **both** apps to one Google Cloud project
   (App integrity > Play Integrity API), and enable the API there.
2. In that project, create a service account and download its JSON key.
3. In this folder:

~~~bash
npx wrangler d1 create promo-codes
~~~

Put the printed id in `wrangler.toml`, then:

~~~bash
npx wrangler d1 execute promo-codes --remote --file=schema.sql
~~~

~~~bash
npx wrangler secret put SERVICE_ACCOUNT < key.json
~~~

~~~bash
npx wrangler deploy
~~~

## Turn the offer on

In each app's `gradle.properties`, set `PROMO_SERVER_URL` to the deployed
address and `PROMO_CLOUD_PROJECT` to the linked Cloud project's **number**.
The button stays hidden while either is blank.

## Load codes

The package is the app the codes unlock; the date is the promotion's end.

~~~bash
node load-codes.mjs com.hereliesaz.stencil_artist 2027-03-01 codes.csv > codes.sql
~~~

~~~bash
npx wrangler d1 execute promo-codes --remote --file=codes.sql
~~~

Codes and keys are git-ignored. Delete `key.json` once the secret is set.

## Count what is left

~~~bash
npx wrangler d1 execute promo-codes --remote --command "SELECT app, COUNT(*) FROM codes WHERE claimant IS NULL GROUP BY app"
~~~

## Limits

- One code per app per device. A buyer with two phones can claim twice.
- A refunded purchase does not take its code back.
- GitHub installs are refused.

## Test

~~~bash
node --test
~~~

No workflow runs these tests.
