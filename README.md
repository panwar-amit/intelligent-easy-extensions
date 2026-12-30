# Intelligent Easy Extensions

Extensions for SAP Commerce that add AI features to a shop **without a build or a new deployment**. They use the [Easy Extension Framework](https://sap.github.io/easy-extension-framework): you install, update and remove them in a running system.

| Extension | Does |
|---|---|
| [agenticshoppingassistant](agenticshoppingassistant/README.md) | OCC services for the [shopping assistant](https://github.com/panwar-amit/spartacus-libraries/tree/main/projects/agentic-shopping-assistant) in the storefront. Connects SAP Commerce with an agentic commerce server |
| [agenticwhatsapp](agenticwhatsapp/README.md) | The same assistant in WhatsApp. The customer approves and pays on the shop's own page |

## Add this repository to SAP Commerce

You need SAP Commerce with the Easy Extension Framework, version 2612 or later. Import this ImpEx in the administration console, or create the same entry in Backoffice under Easy Repositories:

```
INSERT_UPDATE EasyGitRepository; code[unique = true]         ; name                        ; url                                                                 ; branch
                               ; intelligent-easy-extensions ; Intelligent Easy Extensions ; https://github.com/panwar-amit/intelligent-easy-extensions.git ; main
```

Then [update the repository](https://sap.github.io/easy-extension-framework/latest/updating-the-repository/) and [install](https://sap.github.io/easy-extension-framework/latest/installing-an-easy-extension/) the extension you want. Its README says how.

In a cluster, one node needs the node group `integration`. Without it the framework skips the ImpEx of an extension. For one node: `cluster.node.groups=integration`.

## Build and test

The repository is a Gradle project with the [easy-gradle-plugin](https://plugins.gradle.org/plugin/io.github.yannickrobin.easy-gradle-plugin). You need Java 21 and a local SAP Commerce that is built and has the Easy Extension Framework. It does not have to run: its libraries are used to compile and test.

Say once where it is, in `~/.gradle/gradle.properties`. The other settings of the plugin are listed as comments in [gradle.properties](gradle.properties): copy the lines you need, and **never commit the key**.

```properties
sap.commerce.easy.platform.home=/path/to/hybris
```

```bash
./gradlew build                            # compile and test all extensions
./gradlew :agenticshoppingassistant:test   # the tests of one
./gradlew tasks --group easy               # what else the plugin can do
```

- In an IDE, open the folder as a Gradle project.
- A new extension is a folder with an `easy.json` and a `build.gradle`. Gradle finds it by itself.
- The plugin's tasks that install or reload an extension need the `easyapi` extension from [SAP's samples](https://github.com/SAP-samples/easy-extension-samples) and its key.

## Licence

[Apache 2.0](LICENSE)
