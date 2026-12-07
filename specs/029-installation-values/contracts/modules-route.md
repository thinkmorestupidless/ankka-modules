# Contract: the module change route of `players`

On `ModulesEndpoint`, `/v1/casino/brands/<slug>/modules` (spec 021). One route.

| Method and path | ACL | Body | Answer | Refusals |
|---|---|---|---|---|
| `POST /changes` | `Routes.operatorMay(modules.record)` | `{module, change: "applied" \| "moved", version}` | `202 {}`; the fact published on `platform.modules` keyed by `module`, `actor` the signed-in operator's subject (never taken from the body), `channel` absent, `at` the time it was received | `400` naming the field (`module` not a module of the contract, `change` other than the two, `version` not `<major>.<minor>.<patch>` or a build); `401`; `403` |

A repeat publishes again: the topic is a history, and the reader keys by module and time.

`modules.record` is a new permission of the contract (`OperatorPermissions`), carried by the
default role `platform_admin` in the role matrix (spec 030, 032) and by no other default role. The
tool calls the route with the person's own sign-in, got by the device-code flow through the
operators' realm's public client `casino-cli` (research R7), never with a service identity
(constitution III).
