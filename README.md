# Intelligent Easy Extensions

Extensions for SAP Commerce that add AI features to a shop **without a build or a new deployment**. They use the [Easy Extension Framework](https://sap.github.io/easy-extension-framework): you install, update and remove them in a running system.

| Extension | Does |
|---|---|
| [agenticshoppingassistant](agenticshoppingassistant/README.md) | OCC services for the [shopping assistant](https://github.com/panwar-amit/agentic-shopping-assitant-sap) in the storefront. Connects SAP Commerce with an agentic commerce server |

## Add this repository to SAP Commerce

You need SAP Commerce with the Easy Extension Framework, version 2612 or later. Import this ImpEx in the administration console, or create the same entry in Backoffice under Easy Repositories:

```
INSERT_UPDATE EasyGitRepository; code[unique = true]         ; name                        ; url                                                                 ; branch
                               ; intelligent-easy-extensions ; Intelligent Easy Extensions ; https://github.com/panwar-amit/intelligent-easy-extensions.git ; main
```

Then update the repository and install the extension you want. Its README says how.

In a cluster, one node needs the node group `integration`. Without it the framework skips the ImpEx of an extension. For one node: `cluster.node.groups=integration`.

## Licence

[Apache 2.0](LICENSE)
