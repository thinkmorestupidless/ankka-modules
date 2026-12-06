// features/backoffice/configuration.feature (T103; US9, FR-034, FR-035): a configuration value that
// differs from the brand's default is marked; a routing rule is simulated, deployed and rolled back;
// an invitation above the inviter's payments role is refused. The owners are the doubles: the wallet and
// payouts for the withdrawal settings, merchant (shared `payments`) for the routing rules and operators.
//
// The first scenario's value is the wallet's withdrawal turnover multiplier, whose default is 1
// (TurnoverTerms.Default), on the brand's withdrawal settings (research, *Configuration*: no owner keeps a
// minimum withdrawal, which the scenario named before Trevor's decision).
// The second and third scenarios wait on the payments pages (T113) and
// the operators page (T114): the actions and messages they name are looked up here and fail by name until
// those tasks define them.
import { has, render, t, type MessageKey } from "../../../src/shared/messages/index.ts";
import { explain } from "../../../src/shared/refusals.ts";
import { word } from "../../../src/web/areas/word.ts";
import { Actions, type ActionDescription } from "../../../src/web/actions/index.ts";
import type { Identity } from "../../doubles/realm.ts";
import { expect, Given, Then, When, type World } from "../world.ts";

const P = "/v1/casino/backoffice/{brand}";
const B = "/v1/casino/brands/{brand}";
const main = (w: World) => w.page.getByRole("main");

/** An action a later task defines, by its id; fails naming the task until it does. */
function action(id: string, task: string): ActionDescription {
  const a = (Actions as Record<string, ActionDescription>)[id];
  if (!a) throw new Error(`no action "${id}" yet (${task})`);
  return a;
}
/** A message a later task defines, by its key; fails naming the task until it does. */
function message(key: string, task: string): string {
  if (!has(key)) throw new Error(`no message "${key}" yet (${task})`);
  return t(key as MessageKey);
}

// --- a value that differs from the default --------------------------------------------------------------

Given("a brand whose withdrawal turnover multiplier is set to 3, where its default is 1", async ({ world }) => {
  await world.doubles.fixtures("wallet", {
    [`GET ${P}/wallet-config`]: {
      body: {
        contributionRateByGameType: {},
        bonusWageringCounts: true,
        partialSplitsAllowed: true,
        maxConcurrentAwards: null,
        turnover: { multiplier: 3, definition: "gross_wagered" },
        updatedBy: "op-brand-admin",
        updatedAt: "2026-11-10T09:00:00Z",
      },
    },
  });
  await world.doubles.fixtures("payouts", { [`GET ${B}/withdrawal-config`]: { body: { limits: {} } } });
});

When("a brand administrator opens the brand's withdrawal settings", async ({ world }) => {
  await world.signInAs("brand_admin", { to: "/configuration/withdrawals" });
  await expect(main(world).getByRole("heading", { level: 1, name: message("config.withdrawals.title", "T109") })).toBeVisible();
});

Then("the withdrawal turnover multiplier is marked as differing from the default", async ({ world }) => {
  const field = main(world).getByLabel(message("config.withdrawals.multiplier", "T109"));
  await expect(field).toHaveValue("3");
  await expect(field).toHaveAccessibleDescription(new RegExp(t("config.form.differsFromDefault", { value: "1" }).replace(/[()]/g, "\\$&")));
});

// --- a routing rule: draft, simulate, deploy, roll back --------------------------------------------------

const SubBrand = "0b6f2a4e-3c1d-4e8f-9a7b-5c6d7e8f9a0b";
const Draft = {
  rootNodeId: "r",
  nodes: {
    r: { nodeId: "r", branches: [{ conditions: [{ conditionType: "COUNTRY", operator: "IN", value: "BR" }], nextNodeId: "t" }] },
    t: { nodeId: "t", terminals: ["pix-main"] },
  },
};
const Live = { rootNodeId: "r", nodes: { r: { nodeId: "r", terminals: ["card-main"] } } };
const paymentsAdmin: Identity = { sub: "op-payments-admin", name: "Paulo Payments", roles: ["brand_goldvibe", "resource_admin"] };

Given("a draft routing rule", async ({ world }) => {
  await world.doubles.fixtures("merchant.payments", {
    "GET /v1/sub-brands": { body: { subBrands: [{ id: SubBrand, name: "goldvibe", brand: "goldvibe", status: "active" }] } },
    "GET /v1/payments/routing-rules/state": {
      body: {
        liveVersion: 2,
        liveDeployedAt: "2026-11-01T10:00:00Z",
        history: [
          { version: 1, deployedAt: "2026-10-01T10:00:00Z" },
          { version: 2, deployedAt: "2026-11-01T10:00:00Z" },
        ],
        draft: Draft,
        liveTree: Live,
      },
    },
    "POST /v1/payments/routing-rules/simulate": { body: { outcome: "MATCH", terminals: ["pix-main"] } },
    "POST /v1/payments/routing-rules/deploy": { body: { version: 3, deployedAt: "2026-11-16T10:00:00Z" } },
    "POST /v1/payments/routing-rules/rollback/{version}": { status: 204, body: null },
  });
});

/** Takes the action and confirms it, as the payments page offers it (T113). */
async function take(w: World, a: ActionDescription) {
  await main(w).getByRole("button", { name: t(a.label) }).first().click();
  const dialog = w.page.getByRole("dialog");
  await expect(dialog).toContainText(t(a.effect));
  const confirm = dialog.getByRole("button", { name: t("action.confirm") });
  // a dialog keeps its buttons on the screen, however wide its subject (CI's fonts once pushed them off)
  await expect(confirm).toBeInViewport({ ratio: 1 });
  await confirm.click();
  await expect(dialog).toBeHidden();
}

When("a payments administrator simulates it, deploys it and rolls it back", async ({ world }) => {
  await world.signInAs(paymentsAdmin, { to: "/payments/routing" });
  await expect(main(world).getByRole("heading", { level: 1 })).toBeVisible();
  await take(world, action("routing.simulate", "T113"));
  // merchant holds what was deployed, and the page reads its state again after a deploy
  await world.doubles.fixtures("merchant.payments", {
    "GET /v1/payments/routing-rules/state": {
      body: {
        liveVersion: 3,
        liveDeployedAt: "2026-11-16T10:00:00Z",
        history: [
          { version: 1, deployedAt: "2026-10-01T10:00:00Z" },
          { version: 2, deployedAt: "2026-11-01T10:00:00Z" },
          { version: 3, deployedAt: "2026-11-16T10:00:00Z" },
        ],
        draft: null,
        liveTree: Draft,
      },
    },
  });
  await take(world, action("routing.deploy", "T113"));
  await take(world, action("routing.rollback", "T113"));
});

Then("simulating it showed which terminal each deposit it was tried with would reach", async ({ world }) => {
  const simulated = await world.doubles.calls("merchant.payments", { method: "POST", path: "/v1/payments/routing-rules/simulate" });
  expect(simulated.length).toBeGreaterThan(0);
  for (const c of simulated) expect((JSON.parse(c.body) as { tree?: unknown }).tree).toEqual(Draft);
  await expect(main(world)).toContainText("pix-main");
});

Then("the rule in force is the one before it", async ({ world }) => {
  await world.doubles.expectAuthorizedAs("merchant.payments", paymentsAdmin.sub, { method: "POST", path: /^\/v1\/payments\/routing-rules\/(deploy|rollback)/ });
  // deployed as version 3; rolled back to the version in force before it, 2
  const rolledBack = await world.doubles.calls("merchant.payments", { method: "POST", path: /^\/v1\/payments\/routing-rules\/rollback\// });
  expect(rolledBack.map((c) => c.path)).toEqual(["/v1/payments/routing-rules/rollback/2"]);
});

// --- an invitation above the inviter's role ---------------------------------------------------------------

/** merchant's refusal of a role the inviter does not strictly outrank (OperatorsEndpoint: `Privilege.canAssignRole`). */
const Escalation = '{"error":"PRIVILEGE_ESCALATION","message":"PRIVILEGE_ESCALATION"}';

Given("an operator holding the {string} role", async ({ world }, role: string) => {
  const who: Identity = { sub: `op-${role.replace(/_/g, "-")}`, name: `${role} operator`, roles: ["brand_goldvibe", role] };
  await world.doubles.fixtures("merchant.payments", {
    "GET /v1/operators": { body: { operators: [], total: 0 } },
    "POST /v1/operators": { status: 403, body: JSON.parse(Escalation) as unknown },
  });
  await world.signInAs(who, { to: "/team" });
});

When("the operator starts an invitation", async ({ world }) => {
  const invite = action("operator.invite", "T114");
  await main(world).getByRole("button", { name: t(invite.label) }).first().click();
  await expect(world.page.getByRole("dialog")).toContainText(t(invite.effect));
});

Then("the {string} role is not offered, and the page says it is not below the operator's own", async ({ world }, role: string) => {
  const option = world.page.getByRole("dialog").getByLabel(message("team.invite.role", "T114")).locator(`option[value="${role}"]`);
  await expect(option).toBeDisabled();
  await expect(option).toHaveText(t("team.invite.roleAbove", { role: word("team.role", role) }));
});

Then(
  "an invitation with the {string} role asked for directly, not through the page, is refused because the role is above the operator's own",
  async ({ world }, role: string) => {
    // the page offers no such invitation; asked anyway through the backoffice's relay, merchant decides
    const answer = await world.page.request.post(new URL("/api/s/merchant/operators", world.page.url()).href, {
      headers: { "Content-Type": "application/json", "X-Backoffice": "1", Origin: new URL(world.page.url()).origin },
      data: { email: "new.operator@example.test", role, scopeLevel: "platform", scopeId: "*" },
    });
    expect(answer.status()).toBe(403);
    expect(render(explain(403, await answer.text()).message)).toBe(render(explain(403, Escalation).message));
    const asked = await world.doubles.calls("merchant.payments", { method: "POST", path: "/v1/operators" });
    expect(asked.map((c) => (JSON.parse(c.body) as { role?: string }).role)).toEqual([role]);
  },
);

// --- a deposit captured over a limit: credit or refuse (spec 034 FR-004) -------------------------------------
// The backoffice saves the choice through responsible-gambling's settings as the operator; what the brand then
// does with the next such deposit (refused, a case opened) and the audit record naming the operator are
// responsible-gambling's and the wallet's, held in their suites (responsible-gambling `features/DepositsFeatures`,
// `facts/PublishersSuite`; wallet `it/ResponsibleGamblingItSuite`). Here: the choice reaches the owner as this
// operator, and the page shows it as the owner answers it.

Given("an operator holding the brand's configuration permission", async ({ world }) => {
  await world.doubles.fixtures("responsible-gambling", {
    [`GET ${P}/rg/settings`]: { body: { minSessionMinutes: 60, maxBreakDays: 42, capturedOverLimit: "credit" } },
    [`PUT ${P}/rg/settings`]: { body: { minSessionMinutes: 60, maxBreakDays: 42, capturedOverLimit: "refuse" } },
  });
  const me = await world.signInAs("brand_admin", { to: "/configuration/protection-settings" });
  expect(Actions["config.protectionSettings"].permission).toBe("config.brand");
  expect(me.roles.some((r) => r.includes("brand_admin"))).toBe(true);
});

When("they choose that the brand refuses a deposit captured over a limit", async ({ world }) => {
  await expect(main(world).getByRole("heading", { level: 1, name: t("config.protection.title") })).toBeVisible();
  const choice = main(world).getByRole("radiogroup", { name: message("config.protection.capturedOverLimit", "034 T028") });
  await expect(choice.getByRole("radio", { name: message("config.protection.capturedOverLimit.credit", "034 T028") })).toBeChecked();
  await choice.getByRole("radio", { name: message("config.protection.capturedOverLimit.refuse", "034 T028") }).check();
  await take(world, Actions["config.protectionSettings"]);
});

Then("the brand refuses the next one and opens its case", async ({ world }) => {
  const saved = await world.doubles.calls("responsible-gambling", { method: "PUT", path: /\/rg\/settings$/ });
  expect(saved.map((c) => JSON.parse(c.body) as unknown)).toEqual([{ capturedOverLimit: "refuse" }]);
});

Then("the choice is an audit record naming the operator", async ({ world }) => {
  // responsible-gambling's settings audit names the token's subject (`Facts.settingsAudit`, `SettingsChanged.operatorId`)
  await world.doubles.expectAuthorizedAs("responsible-gambling", world.operator!.sub, { method: "PUT", path: /\/rg\/settings$/ });
});
