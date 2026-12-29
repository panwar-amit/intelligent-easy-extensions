# Agentic Shopping Assistant

Gives the [shopping assistant in the storefront](https://github.com/panwar-amit/agentic-shopping-assitant-sap) its OCC services. SAP Commerce passes the questions on to an agentic commerce server and proves with a key or a certificate that it may.

```
storefront  ->  SAP Commerce (OCC, this extension)  ->  agentic commerce server  ->  language model
```

- The browser never reaches the agentic commerce server and never sees a key.
- The customer's token and cookies are not passed on.
- **A shop without this extension has no assistant**: the storefront asks for it, gets "404" and shows nothing.

## Install

**1. Set the properties.** They are listed as comments in [easy.properties](src/main/resources/easy.properties).

1. Choose how SAP Commerce proves who it is: [a key or a certificate](#prove-who-sap-commerce-is).
2. Copy the lines you need from `easy.properties` and remove the `#`.
3. Paste them and set the values:
   - **On your computer:** in `hybris/config/local.properties`. Restart SAP Commerce.
   - **In SAP Commerce Cloud:** in Cloud Portal, in the properties of the environment. Upload a key store there as a security file.

```properties
agenticshoppingassistant.key=<secret, never commit>
```

> **Never commit a key, a password or a key store.** Do not set them in `easy.properties` either: the repository is public, and a value there would replace the one in your `local.properties`.

**2. Add the repository** as the [main README](../README.md) says, and install the extension in Backoffice. The installer asks for:

| Field | Meaning |
|---|---|
| `site` | The base site that gets the assistant, for example `electronics-spa` |
| `url` | The address of this shop on the agentic commerce server, without a path. It must be exactly the shop's `publicUrl` there, because signed logins are made for this address only |

Or in the scripting console:

```groovy
easyInstaller.updateRepository('intelligent-easy-extensions')
easyInstaller.install('intelligent-easy-extensions', 'agenticshoppingassistant', [site: 'electronics-spa', url: 'https://assistant.shop.example'])
```

**3. Try it:**

```bash
curl https://api.shop.example/occ/v2/electronics-spa/easy/shopping-assistant
```

`{"name":"..."}` means that it works. For "404" or "503", read [Problems](#problems).

## Prove who SAP Commerce is

| Property | Meaning |
|---|---|
| `agenticshoppingassistant.key` | A secret that both sides know. The server keeps only its SHA-256 value |
| `agenticshoppingassistant.certificate.path` | A key store (PKCS#12 or JKS) with a private key and its certificate. **It wins over the key** |
| `agenticshoppingassistant.certificate.password` | The password of the key store |
| `agenticshoppingassistant.certificate.alias` | Which entry to use. Needed only if the key store has more than one private key |
| `agenticshoppingassistant.server.certificate.path` | A PEM file with the certificate of the server or its issuer. Needed only if Java does not trust it already, for example on your own computer |

Secrets are only properties. They are never saved in the database, and never logged. Changed files are used at once.

### With a key

```bash
openssl rand -hex 32                                  # the key, for SAP Commerce
printf %s "THE KEY" | shasum -a 256 | cut -d' ' -f1   # its SHA-256 value, for the server
```

On the server, in the shop's entry: `chat: { callers: { keySha256: ["..."] } }`.

### With a certificate

```bash
keytool -genkeypair -alias shop -keyalg EC -groupname secp256r1 -dname CN=my-shop -validity 365 -storetype PKCS12 -keystore shopping-assistant.p12
keytool -exportcert -rfc -alias shop -keystore shopping-assistant.p12 > shop.pem
```

- Give `shop.pem` to the server: `chat: { callers: { certificates: ["-----BEGIN CERTIFICATE-----..."] } }`. The file has no secret.
- **On your computer**, set the full path of the key store in `agenticshoppingassistant.certificate.path`.
- **In SAP Commerce Cloud**, upload the key store in Cloud Portal as a security file. It arrives in the folder `config/security`, so the property needs only its name, for example `shopping-assistant.p12`. Set the password as a property.

For each question SAP Commerce signs a short login with the private key, which is good for 60 seconds and for this server only. If a gateway before the server asks for a certificate when the connection opens (mutual TLS), the same certificate is used.

To renew a certificate, let the server know the old and the new one for some days. It takes a list. A certificate that is missing or out of date stops the assistant. The extension never falls back to the key.

## Name the assistant

The storefront shows the name in the chat, and the assistant introduces itself with it.

The name is **Easy**. To change it, edit this line in [easy.properties](src/main/resources/easy.properties), push it, update the repository in SAP Commerce and reinstall the extension:

```properties
agenticshoppingassistant.name=Easy
```

| Property | Meaning |
|---|---|
| `agenticshoppingassistant.name` | The name on all sites, 2 to 60 characters. The value in `easy.properties` replaces one in `local.properties` |
| `agenticshoppingassistant.name.SITE` | The name on one site, for example `agenticshoppingassistant.name.electronics-spa`. It wins, and you can also set it in `local.properties` or Cloud Portal |

If neither is set, the name comes from the agentic commerce server (`chat.name` in the shop's entry there).

## Where the connection is kept

In the API registry (Backoffice, API Destinations):

| Entry | Holds |
|---|---|
| Destination target `agentic-commerce` | The group |
| Endpoint `agentic-shopping-assistant`, `v1` | What the server offers, [as OpenAPI](src/main/resources/openapi/chat-v1.json) |
| Consumed destination `agentic-shopping-assistant-SITE` | The address of the server for one base site |

- **Another site:** make one more consumed destination, with the ID of the site at the end. Nothing else is needed.
- **Pause the assistant for a site:** set its consumed destination to inactive. The icon disappears with the next page.

## Services

| Address below `/occ/v2/SITE/easy` | Does |
|---|---|
| `GET /shopping-assistant` | The assistant's name, or 404 if this site has none |
| `POST /shopping-assistant/messages?lang=en&curr=USD` | One question. The answer comes in pieces, as server-sent events |

```bash
curl -N -H 'Content-Type: application/json' -d '{"message":"Show me a camera under 200 dollars"}' \
  'https://api.shop.example/occ/v2/electronics-spa/easy/shopping-assistant/messages?lang=en&curr=USD'
```

Both are open to guests on purpose, like the product search. They give no customer, cart or order data: the storefront does everything in the cart with the customer's own sign-in. The limits on the number of questions are on the agentic commerce server.

## Uninstall

Uninstall it in Backoffice, or with `easyInstaller.uninstall('intelligent-easy-extensions', 'agenticshoppingassistant')`. The services and the three kinds of registry entries go away, for all sites, and the assistant disappears from the storefront, also where a chat is open. Your properties and the uploaded key store stay: remove them yourself.

## Problems

| You see | Reason |
|---|---|
| 404 "Service not found" | The extension is not installed, or the installation did not finish. Look at its events in Backoffice |
| 404 "This site has no assistant" | No active consumed destination for this site, or neither key nor certificate is set |
| 503 | The server does not answer or refuses the key or certificate. The log of SAP Commerce has the reason |
| 500 in the first seconds after a start | The framework loads its extensions after the server has started |
| Installed, but there are no registry entries | No node has the group `integration`, see the [main README](../README.md) |
| The answer comes all at once | A proxy before SAP Commerce collects it. Switch off buffering for this address |
| One node still behaves as before an update | Restart that node |

## Work on it

The repository is a Gradle project, see the [main README](../README.md#build-and-test). `./gradlew :agenticshoppingassistant:test` runs the tests of this extension.
