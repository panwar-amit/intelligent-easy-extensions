# Agentic WhatsApp

Customers write to the shop in WhatsApp, and the shop's assistant answers. It finds products, fills a cart and sends a button. **The customer approves and pays on the shop's own page.**

```
WhatsApp  ->  Meta  ->  SAP Commerce (this extension)  ->  agentic commerce server  ->  language model
```

- It needs [agenticshoppingassistant](../agenticshoppingassistant/README.md), which knows the server and proves who asks.
- Only messages with Meta's signature are taken. Without all three secrets, WhatsApp is off.
- After the payment, the customer gets a message that the order is placed, usually within half a minute. Nobody has to ask for it.
- A phone number is no sign-in. The assistant sees no account and no older orders.

## Install

**1. Prepare.** You need:

- `agenticshoppingassistant`, installed and working for the site.
- On the agentic commerce server: `messengers: [whatsapp]` in the shop's `chat`.
- An app at Meta with WhatsApp. The [WhatsApp guide](https://github.com/apanwar/agentic-commerce-sap/blob/main/docs/integrations/whatsapp.md) has all steps, and a way to try it without Meta.
- The Easy Extension Framework with [pull request 584](https://github.com/SAP/easy-extension-framework/pull/584). Without it, Meta cannot check the address of the shop.

**2. Set the secrets.** They are listed as comments in [easy.properties](src/main/resources/easy.properties). On your computer, put them into `hybris/config/local.properties` and restart. In SAP Commerce Cloud, put them into Cloud Portal, in the properties of the environment.

```properties
agenticwhatsapp.appSecret=<secret, never commit>
agenticwhatsapp.verifyToken=<secret, never commit>
agenticwhatsapp.accessToken=<secret, never commit>
```

> **Never commit a secret or a token.** Do not set values in `easy.properties` either: the repository is public, and a value there would replace the one in your `local.properties`.

**3. Install.** [Update the repository](https://sap.github.io/easy-extension-framework/latest/updating-the-repository/) and [install](https://sap.github.io/easy-extension-framework/latest/installing-an-easy-extension/) `agenticwhatsapp`. The installer asks for:

| Field | Meaning |
|---|---|
| `whatsappSite` | The base site whose assistant answers, for example `electronics-spa` |
| `whatsappPhoneNumberId` | The phone number ID from Meta's page API Setup. It is not the phone number itself |

**4. Tell Meta the address:** `https://api.shop.example/occ/v2/SITE/easy/whatsapp`, with your verify token, and subscribe to the field `messages`.

## Settings

| Property | Meaning | If you say nothing |
|---|---|---|
| `agenticwhatsapp.messagesPerHour` | How many messages of one customer are answered in an hour | 30 |
| `agenticwhatsapp.pictures` | Pictures of products in one answer, 0 to 3. Meta counts each one as a message | 1 |
| `agenticwhatsapp.text.*` | What the shop says itself, for example the greeting that says that this is an AI | English texts |

**Another phone number or site:** make one more consumed destination in the API registry with the target `agentic-whatsapp`. Its ID is `agentic-whatsapp-SITE`, its address `https://graph.facebook.com/v27.0/PHONE-NUMBER-ID`. All numbers of one Meta app use the same callback address. **Pause a site:** set its destination to inactive.

## What is saved

| What | How long |
|---|---|
| The text of a message, the phone number and Meta's IDs | Until the message is answered, usually some seconds |
| Where to write when the order is placed: the phone number or Meta's ID, after a link to pay was sent | Until the order is placed or closed, at most 23 hours |
| The conversation. It is encrypted by the agentic commerce server, and SAP Commerce cannot read it | 7 days after the last message |
| A hash of the customer and of each message, so nothing is answered twice | 8 days |

Two cron jobs, `agenticWhatsAppConversationsCronJob` and `agenticWhatsAppMessagesCronJob`, delete old data each hour. The log has no texts and no phone numbers.

In a cluster, any node can take a message. The database makes sure that only one node answers a customer at a time. If that node stops before it began, another one answers.

## Uninstall

[Uninstall](https://sap.github.io/easy-extension-framework/latest/uninstalling-an-easy-extension/) `agenticwhatsapp`. The services, the cron jobs and the registry entries go away, for all sites. Remove the callback address at Meta and your properties yourself.

## Problems

| You see | Reason |
|---|---|
| Meta does not accept the callback address | Not all three secrets are set, the verify token is different, the certificate is not valid, or the framework is too old |
| "A message for WhatsApp was refused" in the log | `appSecret` is not the one of this app |
| Messages arrive, but there is no answer | The phone number ID in the destination is wrong, or the destination is inactive |
| "Meta refuses the access token" in the log | The token is out of date. Make a new one |
| "Meta did not take a message" with status 400 | With a test number: you did not add the customer's number at Meta |
| The customer paid, but gets no message | The agentic commerce server is older than this extension, or the customer paid more than 23 hours after the link. Each order is told once: if Meta does not take the message, it is not sent again. The customer can ask in the chat |
| The customer reads "I cannot answer at the moment" | The assistant is off, `messengers` is missing on the server, or a limit is reached. The log has the status |
