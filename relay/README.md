# Relay

**You may not need this.** Notifications work without a relay as long as the app is connected to your computers. Settings > Notifications > Stay connected says how long that is. A relay is only needed to wake a phone that is not connected.

With a relay your own computers can wake your phone. A computer with T3 Code sends a signed webhook to this relay, and the relay hands an empty message for that phone to Firebase. The phone then asks its computer what is new.

Everybody runs their own relay. There is none in the app, and none that is there for all. You put yours up once and enter its address and password on every phone. The APK from the releases works with it and with your own Firebase project as it is, since it [gets the values of that project while it runs](https://firebase.google.com/docs/projects/multiprojects). Nothing has to be built.

The relay keeps no list, no log and no file, only counts for the current minute, and in its memory for ten minutes who was shut out. The phone's name at Firebase stands in the address the computer calls, sealed to the relay's key by the phone itself.

```
computer ── signed webhook ──▶ relay ── "look, kP3xW9qLm2" ──▶ Firebase ──▶ phone ── "what is new?" ──▶ computer
```

## What a relay can see

T3 Code writes more into its webhook than this relay passes on: the name of the event, such as `thread.run_settled`, the ids of the project, the thread and the run, and how the run ended. The relay also sees when it comes, from which address of the internet, and which phone it is for. It gets no messages, no titles, no names of files and no code.

This code needs the body only to check its signature and to answer T3 Code's first handshake. It keeps none of it, and Google gets only the phone's name, one meaningless word and whether it is urgent. But nobody can tell from outside which code a relay runs. One that somebody sends you as a link may run other code and write down all of the above. Use a relay only if you trust whoever runs it.

## Put it up

You need a Google account, a free [Cloudflare account](https://dash.cloudflare.com/sign-up), [Node](https://nodejs.org) 22 or newer, and this folder on your computer.

### 1. Firebase

1. Open the [Firebase console](https://console.firebase.google.com) and create a project. It needs neither Analytics nor a payment method.
2. Add an Android app to it with the package name `dev.mako.vita.code`. Leave the field for a signing certificate empty. Messages [need none](https://firebase.google.com/docs/android/troubleshooting-faq), and Google takes the same app with the same certificate in one project only.
3. Download `google-services.json`. Skip the steps about code.

### 2. Restrict the API key

The key in `google-services.json` is [no secret](https://firebase.google.com/docs/projects/api-keys). Your relay hands it to every phone that asks. Restrict it all the same, so that it is of little use for anything else.

1. Open [Credentials](https://console.cloud.google.com/apis/credentials) in Google Cloud, choose your project and then "Android key (auto created by Firebase)".
2. Under "Application restrictions" choose "Android apps" and add the package name `dev.mako.vita.code` with the SHA-1 fingerprint of the released app:
   ```
   08:50:BD:36:8B:80:ED:A6:F0:DE:B4:F2:3F:55:41:5A:AF:5B:25:4E
   ```
3. Under "API restrictions" keep the list Firebase has made. It has to hold "Firebase Installations API" and "FCM Registration API".

Google asks for the SHA-1 here. To check that your APK is the released one, compare its SHA-256, which `apksigner verify --print-certs` prints:

```
EB:8E:3C:A7:59:71:90:8E:7D:18:82:A8:60:3B:21:13:B5:DD:87:D8:B9:98:F6:43:FF:70:F2:E8:3F:40:02:10
```

If you build the app yourself, use the fingerprint of your own certificate. A debug build is another app to Google, `dev.mako.vita.code.debug`, and has to be added to the Firebase project and to the key as well.

### 3. A service account

The relay sends with it. This one is secret.

1. Open [Service accounts](https://console.cloud.google.com/iam-admin/serviceaccounts), choose your project and create an account.
2. Give it the role "Firebase Cloud Messaging API Admin", or one of your own that holds only `cloudmessaging.messages.create`.
3. Under "Keys" add a new key of the type JSON. Save the file outside of this repository.

### 4. Publish

```sh
npx wrangler@4.172.1 login
sh publish.sh path/to/service-account.json path/to/google-services.json
```

On a new Cloudflare account, first open Workers & Pages in the dashboard once and choose a name for your `workers.dev` address.

The script runs the tests, publishes the code, makes the relay's own key and hands all of it to Cloudflare. It asks for a password. Only phones that have it can use your relay. Choose one of 12 to 64 letters, digits or signs, or press Enter, and the script makes one and shows it once. No other secret goes into a file, an argument or the output. At the end it prints the address of your relay. Then delete the key file of the service account, since Cloudflare has it now. For a key that lies in a password manager: `… | sh publish.sh - path/to/google-services.json`.

To publish a newer version, run `sh publish.sh` without a file. The relay keeps what it was given. `sh publish.sh --password` sets another password, which every phone then has to enter.

### 5. The phone

1. In the app, open Settings > Notifications > Relay, enter the address and the password and touch "Use for pushes". The app checks the relay and says what is wrong, if anything is.
2. Turn on alerts on the page before, if they are off.
3. For more phones, "Share relay" shows a code and a link. Both contain the password, so send them only to people who may use your relay. A link only fills in the fields. The other phone uses it once its user confirms.

### 6. Try it

Open `https://your-relay/v1/app` in a browser. It shows the values the app gets. If `apps` is empty, the relay lacks `google-services.json`, or that is from another project than the service account.

Then give an agent a short task, leave the app and lock the phone. The alert should come when the agent is done. If a computer can't send pushes, Settings > Notifications names it and says why.

## What it costs

Nothing, as long as it is yours. Firebase Cloud Messaging is [free](https://firebase.google.com/pricing) and needs no payment method. Cloudflare's free plan takes [100,000 requests a day](https://developers.cloudflare.com/workers/platform/limits/) for all your Workers together. Beyond that it answers with an error until midnight UTC, and sends no bill. Only on the paid plan do further requests cost money.

## Who can use it

Whoever has the address and the password. The phone seals the password into each address it gives to a computer, so neither that computer nor anybody on the way can read it. The relay writes it down nowhere and never answers with it. What `/v1/app` hands out is public and lets nobody send.

Without the password a request gets 410. It reaches neither Google nor the counts of your phones. Even with it, nobody can wake a phone without knowing its name at Firebase, which only the phone, Google and the relay know.

These are the numbers for one minute:

| Name | Limit | Counts |
| --- | --- | --- |
| `computer` | 20 | Messages from one computer to one phone |
| `phone` | 60 | Messages to one phone |
| `all` | 600 | Messages to Google for phones with the password |
| `share` | 120 | Messages to Google from one address of the internet, or one IPv6 /48 |
| `gone` | 10 | Those of them for phones Google does not know. Who sends more is shut out for ten minutes |
| `caller` | 30 | Requests without the password from one address of the internet, or one IPv6 /48 |

To change one, write the new number into both `src/setup.js` and `wrangler.jsonc`, and run `sh publish.sh`. Cloudflare counts in each of its locations separately.

### What somebody with the password can still do

- Use the relay for phones of their own, up to 120 messages a minute from one address of the internet.
- Hold everybody's pushes back from several places at once. Five addresses with real phones of their own, or some sixty that make phones up, use up the 600 a minute for as long as they go on.
- Shut out a computer that shares their address of the internet, such as one in the same home or office, by making up phones there.
- Pass the password on.

They can't read anything and can't wake your phone. If it happens, set another password with `sh publish.sh --password` and enter it on your own phones.

### What cannot be prevented

Cloudflare counts every request to your relay, also those it turns away. A stranger who knows the address can use up the 100,000 a day of the free plan. Pushes then stop until midnight UTC. Your phones notice within the hour and stay connected as they do without pushes. It costs you nothing. What you can do:

- Keep the address to yourself. Choose another `name` in `wrangler.jsonc` before you publish, one that nobody guesses.
- If somebody floods it, publish it under another `name`, enter the new address on your phones, and delete the old Worker.
- Put it on a domain of your own at Cloudflare and add a [rate limiting rule](https://developers.cloudflare.com/waf/rate-limiting-rules/). What it blocks [does not count](https://developers.cloudflare.com/workers/observability/metrics-and-analytics/) as a request to your Worker. The free plan has one such rule.
- Run it on a server of your own, as below.
- Stay on the free plan. On the paid plan such requests cost money.

## Remove everything

1. On each phone: Settings > Notifications > Relay > Remove. Your computers and Google forget the phone.
2. `npx wrangler@4.172.1 delete` in this folder takes the relay and its secrets off Cloudflare.
3. Delete the project in the [Firebase console](https://console.firebase.google.com) under Project settings. The service account and the API key go with it.

## Without Cloudflare

The same code runs in Node, behind any proxy that brings a certificate. T3 Code only sends to public `https` addresses.

```sh
docker build -t vita-push-relay .
docker run -p 127.0.0.1:8787:8787 -v ./secrets:/run/secrets:ro \
  -e RELAY_KEYS_FILE=/run/secrets/relay-key -e SERVICE_ACCOUNT_FILE=/run/secrets/service-account.json \
  -e GOOGLE_SERVICES_FILE=/run/secrets/google-services.json -e PASSWORD_FILE=/run/secrets/password vita-push-relay
```

`password` holds the password, 12 to 64 letters, digits or signs. `relay-key` is made with `openssl genpkey -algorithm EC -pkeyopt ec_paramgen_curve:P-256 -outform DER | base64`. The port is open to this machine alone, where the proxy asks it. From outside anybody could write the header below themselves. Switch the proxy's access log off for `/v1/`. To count per caller the relay has to know the caller: have the proxy write its address into a header, over whatever came in, and name that header in `CALLER_HEADER`. Without it nothing slows down whoever tries passwords, and whoever has the password can use up all 600 messages a minute from one place. The limits stand in `src/setup.js`.

## What it answers

| Answer | When |
| --- | --- |
| 200 | Handed on. For T3 Code's first handshake, with its challenge |
| 401 | Not signed with the phone's secret, or not from the last five minutes |
| 410 | The address opens with no key of ours, lacks the password, has ended, or its phone has left Firebase. T3 Code does not try again |
| 413 | More than 16 KB |
| 429 | More in a minute than the limits above. T3 Code tries again after 30 seconds |
| 503 | Google can't be reached. T3 Code tries again |

`GET /v1/app` answers with the relay's public key and with what names the app in your Firebase project: the project, its number, the app's id and its API key. All of that is public, and a value of any other shape is left out. `GET /v1/key` answers with the public key alone.

## Change the key

`RELAY_KEYS` holds one or more private keys with commas between them, the newest first. The app asks for the key once a day and makes its addresses anew by itself. An address lives for three days, so an old key can go after four.

## Test

```sh
npm test
```

There are no dependencies. Google and Cloudflare are played by `test/google.js` and `test/wrangler.js`. `test/address.json` holds addresses the app's tests seal and these tests open.
