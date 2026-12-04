package io.eitheror.casino.contract.access

import com.thinkmorestupidless.ankka.auth.oidc.Oidc
import com.thinkmorestupidless.ankka.http.{Acl, AuthDecision, Caller, Callers, CallerMatcher, HttpProblem, Principal, RequestContext}
import io.eitheror.casino.contract.Layout
import io.eitheror.casino.contract.Layout.GrantTarget

/**
 * The six route classes of spec 001 FR-020, as the only ACLs a casino service declares
 * (contracts/routes.md, SC-003). Issuers are configured by the brands tool: `player` is the brand's
 * `casino-<slug>` realm, `staff` the `eitheror` realm (research R6). Every check is on the verified
 * token's issuer and realm roles, never on a claim a client stamps (decision 0045).
 */
object Routes:

  /** Refusal codes, as the routes contract names them. */
  object Refusal:
    val WrongBrand      = "wrong_brand"
    val BrandNotInRoles = "brand_not_in_roles"
    val NotAffiliate    = "not_affiliate"
    val WrongIssuer     = "wrong_issuer"
    /** An operator of the payments backoffice reading or changing outside their level (spec 004 FR-002). */
    val ScopeViolation  = "scope_violation"
    /** A staff token with no role of the payments backoffice's privilege table (spec 004 FR-033). */
    val NotPaymentsOperator = "not_payments_operator"
    /** A caller admitted by a grant that is not a registered machine, on a machine's route (spec 012 FR-020). */
    val NotMachine      = "not_machine"
    /** A service that has not yet read its brand's roles from `players` (spec 030 contracts/roles.md). */
    val RolesUnread     = "roles_unread"

  /** The issuer names the brands tool renders into `ANKKA_AUTH_ISSUERS`. */
  val PlayerIssuer = "player"
  val StaffIssuer  = "staff"

  /** The project's own brand, from the environment the brands tool renders (`CASINO_BRAND`). */
  def brandFromEnvironment: String =
    sys.env.getOrElse("CASINO_BRAND", throw IllegalStateException("CASINO_BRAND is not set: a brand service is deployed by the brands tool"))

  /** Served with no sign-in: registration, sign-in flows, a click, a join link. A provider's webhook verifies its own signature. */
  val public: Acl = Acl.AllowAll

  /** A player of this brand, signed in at `casino-<slug>`. */
  def player(slug: String, authenticate: => Acl = Oidc.authenticate()): Acl =
    refine(authenticate) { p =>
      if p.issuer.contains(PlayerIssuer) && realmOf(p).contains(s"casino-$slug") then None
      else Some(s"${Refusal.WrongBrand}: this is brand $slug")
    }

  /**
   * The claim a player token carries the player's id in: `players` mints the id and writes it on the
   * realm user (spec 008), and the realm maps it into the token. The token's `sub` is the realm's own
   * user id, never the player's.
   */
  val PlayerIdClaim = "eitheror_twin_id"

  /** The player a token admitted by [[player]] names, as the original reads it (`claims.twinId`, its last segment). */
  def playerId(p: Principal): Option[String] =
    p.claims.get(PlayerIdClaim).map(_.split('/').last).filter(_.nonEmpty)

  /** An operator whose realm roles name this brand, or a platform administrator. */
  def operator(slug: String, authenticate: => Acl = Oidc.authenticate()): Acl =
    refine(authenticate)(operatorRefusal(_, slug))

  /**
   * Why `p` may not act as an operator of `slug` holding one of `roles` (none: any operator of it),
   * in the words [[operator]] and [[operatorHolding]] refuse with; `None` when it may. For a service
   * that serves many brands and reads the brand from its path, behind [[staff]].
   */
  def operatorRefusal(p: Principal, slug: String, roles: String*): Option[String] =
    if !p.issuer.contains(StaffIssuer) then Some(s"${Refusal.WrongIssuer}: operators sign in at the eitheror realm")
    else if !(p.roles.contains(s"brand_$slug") || p.roles.contains("platform_admin")) then Some(s"${Refusal.BrandNotInRoles}: no role names brand $slug")
    else if roles.nonEmpty && !roles.exists(heldInBrand(p, slug, _)) then Some(s"$Forbidden: the ${roles.head} permission is needed")
    else None

  /** `role` held in brand `slug` (spec 032): named for it, except `platform_admin`, which is held bare. */
  private def heldInBrand(p: Principal, slug: String, role: String): Boolean =
    if role == OperatorPermissions.PlatformAdmin then p.roles.contains(role) else BrandRoles.holds(slug, p.roles, role)

  /**
   * Any staff token at the `eitheror` realm: the ACL of an endpoint whose routes name the brand in
   * their path and check it with [[operatorRefusal]].
   */
  def staff(authenticate: => Acl = Oidc.authenticate()): Acl =
    refine(authenticate) { p =>
      if p.issuer.contains(StaffIssuer) then None else Some(s"${Refusal.WrongIssuer}: operators sign in at the eitheror realm")
    }

  /**
   * Spec 030 FR-008: an operator of this brand whose roles carry `permission`, as the brand's roles
   * stand in `bags` (contracts/roles.md). The refusals are [[operator]]'s, then `forbidden` naming the
   * permission; until `bags` has first read the brand's roles the decision is unavailable (503 with
   * `Retry-After`), never a guess. `platform_admin` is admitted to every permission. No role is named.
   */
  def operatorMay(slug: String, permission: String, bags: RoleBags, authenticate: => Acl = Oidc.authenticate()): Acl =
    require(OperatorPermissions.known(permission), s"$permission is not a permission of contract.access.OperatorPermissions")
    decideAllowed(authenticate) { (allowed, principal) =>
      operatorRefusal(principal, slug) match
        case Some(refusal) => AuthDecision.Forbidden(refusal)
        case None =>
          bags.permissionsOf(slug, principal.roles) match
            case None                           => AuthDecision.Unavailable(s"${Refusal.RolesUnread}: the brand's roles have not been read yet")
            case Some(held) if held(permission) => allowed
            case Some(_)                        => AuthDecision.Forbidden(s"$Forbidden: the $permission permission is needed")
    }

  /** A brand operator without the role a route needs (spec 023 FR-004). */
  val Forbidden = "forbidden"

  /**
   * An operator of this brand, as [[operator]], who also holds one of `roles` (spec 023 FR-004: the
   * `markets` permission, with `platform_admin` beside it): refused `forbidden`, naming the first role,
   * when they hold none. The realm's roles are the permissions (`brands/_realm`).
   */
  def operatorHolding(slug: String, roles: String*)(authenticate: => Acl = Oidc.authenticate()): Acl =
    require(roles.nonEmpty, "a route names the role it needs")
    refine(authenticate)(operatorRefusal(_, slug, roles*))

  /**
   * The payments backoffice's privilege table (spec 004 research R10; the original's
   * `PrivilegeCheck.roleLevels`): a role and its level. An operator holds the highest of theirs.
   */
  val PaymentsRoles: Map[String, Int] = Map(
    "platform_admin"     -> 100,
    "compliance_officer" -> 60,
    "fraud_analyst"      -> 60,
    "resource_owner"     -> 50,
    "resource_admin"     -> 40,
    "support_agent"      -> 30,
    "resource_operator"  -> 30,
    "resource_finance"   -> 25,
    "resource_developer" -> 20,
    "resource_viewer"    -> 10
  )

  /** The claims an operator's level comes from (decision 0050); never `customer_id`, which names the deployment. */
  val ScopeLevelClaim = "eitheror_scope_level"
  val ScopeIdClaim    = "eitheror_scope_id"

  /** The levels an operator of the payments backoffice may hold, as the claim spells them. */
  val PaymentsScopeLevels: Set[String] = Set("platform", "holding", "company", "sub_brand")

  /**
   * An operator of the shared payments (spec 004 FR-033): signed in at the `eitheror` realm, holding
   * a role of the payments privilege table, with a level and, below the platform, the id of the
   * holding, company or sub-brand they stand at. What the level permits is the service's to check
   * against its hierarchy; a token with no level grants nothing rather than everything.
   */
  def paymentsOperator(authenticate: => Acl = Oidc.authenticate()): Acl =
    refine(authenticate) { p =>
      val level = p.claims.get(ScopeLevelClaim).map(_.trim).filter(_.nonEmpty)
      val id    = p.claims.get(ScopeIdClaim).map(_.trim).filter(_.nonEmpty)
      if !p.issuer.contains(StaffIssuer) then Some(s"${Refusal.WrongIssuer}: operators sign in at the eitheror realm")
      else if !p.roles.exists(PaymentsRoles.contains) then Some(s"${Refusal.NotPaymentsOperator}: no role of the payments backoffice")
      else
        level match
          case None => Some(s"${Refusal.ScopeViolation}: the token names no $ScopeLevelClaim")
          case Some(l) if !PaymentsScopeLevels(l) => Some(s"${Refusal.ScopeViolation}: '$l' is not an operator's level")
          case Some(l) if l != "platform" && id.isEmpty => Some(s"${Refusal.ScopeViolation}: the token names no $ScopeIdClaim")
          case _ => None
    }

  /**
   * A service of `project` by its identity, or through the installation's ingress a payments operator
   * (a status page both read, spec 005 FR-023). The project is named because an authenticating ACL is
   * not told the service's own; outside a cluster every caller is local and admitted, as
   * `Acl.allowCallers` admits it.
   */
  @deprecated("spec 034 FR-011: a status route is the payments operator's alone (paymentsOperator)", "0.2.0")
  def projectOrPaymentsOperator(project: String, authenticate: => Acl = Oidc.authenticate()): Acl =
    lazy val operator = paymentsOperator(authenticate)
    Acl.Authenticate { (context: RequestContext) =>
      context.caller match
        case Caller.Service(`project`, name) => AuthDecision.Allow(Principal(s"service:$project/$name"))
        case Caller.Local                    => AuthDecision.Allow(Principal("local"))
        case Caller.Gateway =>
          operator match
            case Acl.Authenticate(decide) => decide(context)
            case _                        => AuthDecision.Forbidden("not permitted by this endpoint's acl")
        case _ => AuthDecision.Forbidden("not permitted by this endpoint's acl")
    }

  /** An affiliate, on the programme's routes. */
  def affiliate(authenticate: => Acl = Oidc.authenticate()): Acl =
    refine(authenticate) { p =>
      if p.issuer.contains(StaffIssuer) && p.roles.contains("affiliate") then None
      else Some(s"${Refusal.NotAffiliate}: the affiliate role is required")
    }

  /**
   * The roles that make an affiliate manager of a brand in the programme (spec 013 research R11), each
   * held named for that brand (spec 032 FR-012); `platform_admin` manages every brand.
   */
  val AffiliateManagerRoles: Set[String] = Set("affiliate_manager", "brand_admin")

  /** A refusal on the programme's manager routes. */
  val NotAffiliateManager = "not_affiliate_manager"

  /**
   * A manager of the shared affiliate programme (spec 013 FR-004): signed in at the `eitheror` realm
   * holding `affiliate_manager`, `brand_admin` or `platform_admin`. Which brands they manage is
   * [[managedBrands]], checked by the route.
   */
  def affiliateManager(authenticate: => Acl = Oidc.authenticate()): Acl =
    refine(authenticate) { p =>
      if !p.issuer.contains(StaffIssuer) then Some(s"${Refusal.WrongIssuer}: managers sign in at the eitheror realm")
      else if !managedBrands(p).isEmpty then None
      else Some(s"$NotAffiliateManager: the affiliate_manager role is required")
    }

  /**
   * The brands `p` manages in the programme: every brand for `platform_admin`, else each brand `b` it
   * holds (`brand_<b>`) and holds `affiliate_manager` or `brand_admin` named for `b` (spec 032 FR-012).
   */
  def managedBrands(p: Principal): BrandSet =
    brandsOf(p) match
      case BrandSet.Every       => BrandSet.Every
      case BrandSet.Only(slugs) => BrandSet.Only(slugs.filter(b => AffiliateManagerRoles.exists(BrandRoles.holds(b, p.roles, _))))

  /** The brands a staff principal holds: every brand for `platform_admin`, else its `brand_<slug>` roles. */
  enum BrandSet:
    case Every
    case Only(slugs: Set[String])

    def holds(slug: String): Boolean = this match
      case Every       => true
      case Only(slugs) => slugs(slug)

    def isEmpty: Boolean = this match
      case Every       => false
      case Only(slugs) => slugs.isEmpty

  def brandsOf(p: Principal): BrandSet =
    if p.roles.contains("platform_admin") then BrandSet.Every
    else BrandSet.Only(p.roles.flatMap(brandOfRole))

  /**
   * The brand `brand_<slug>` names; never a default role (`brand_admin` is not the brand `admin`) nor a
   * role named for a brand (spec 032 research R3).
   */
  def brandOfRole(role: String): Option[String] =
    Option.when(role.startsWith("brand_") && role.length > 6 && !role.contains(BrandRoles.Separator) &&
      !OperatorPermissions.DefaultRoles.contains(role))(role.drop(6))

  /** Refusals on the shared audit's routes (spec 018 contracts/routes.md). */
  val NotAuditCompliance  = "not_audit_compliance"
  val NotInstallationOwner = "not_installation_owner"

  /** The installation's compliance role on the shared audit (spec 018 FR-016): every brand. */
  val AuditCompliance = "audit_compliance"

  /**
   * A brand's compliance role on the shared audit (spec 018 FR-016), one per brand, made by the modules
   * tool beside `brand_<slug>`. Granted and revoked brand by brand: `brand_compliance` and `brand_<slug>`,
   * which say what a person does in a brand's own services, do not bear on the audit.
   */
  def complianceRole(slug: String): String = s"audit_compliance_$slug"

  val CompliancePrefix = "audit_compliance_"

  /** A brand's re-identification role (spec 018 FR-016), held beside that brand's compliance role. */
  def reidentifyRole(slug: String): String = s"reidentify_$slug"

  /** Anyone signed in at the eitheror realm: for a route that must record whom it refuses (spec 018 FR-018). */
  def staffMember(authenticate: => Acl = Oidc.authenticate()): Acl =
    refine(authenticate) { p =>
      if p.issuer.contains(StaffIssuer) then None else Some(s"${Refusal.WrongIssuer}: staff sign in at the eitheror realm")
    }

  /**
   * A compliance officer of the shared audit (spec 018 FR-016): `audit_compliance`, or at least one
   * `audit_compliance_<slug>`. Which brands they read is [[auditScope]],
   * checked by the route, since the brand is a filter there and not a path segment.
   */
  def auditCompliance(authenticate: => Acl = Oidc.authenticate()): Acl =
    refine(authenticate) { p =>
      if !p.issuer.contains(StaffIssuer) then Some(s"${Refusal.WrongIssuer}: compliance signs in at the eitheror realm")
      else if !auditScope(p).isEmpty then None
      else Some(s"$NotAuditCompliance: audit_compliance, or a brand's audit_compliance_<slug>, is required")
    }

  /** The brands a principal may read in the shared audit: every brand for `audit_compliance`, else each `audit_compliance_<slug>` it holds. */
  def auditScope(p: Principal): BrandSet =
    if p.roles.contains(AuditCompliance) then BrandSet.Every
    else BrandSet.Only(p.roles.collect { case r if r.startsWith(CompliancePrefix) && r.length > CompliancePrefix.length => r.drop(CompliancePrefix.length) }.toSet)

  /**
   * Whether a principal may re-identify at a brand (spec 018 FR-017): `audit_compliance_<slug>` and
   * `reidentify_<slug>`. The installation's compliance role alone never may.
   */
  def reidentifies(p: Principal, slug: String): Boolean =
    p.issuer.contains(StaffIssuer) && p.roles.contains(complianceRole(slug)) && p.roles.contains(reidentifyRole(slug))

  /** An installation owner (spec 018): `platform_admin` at the eitheror realm. */
  def installationOwner(authenticate: => Acl = Oidc.authenticate()): Acl =
    refine(authenticate) { p =>
      if !p.issuer.contains(StaffIssuer) then Some(s"${Refusal.WrongIssuer}: owners sign in at the eitheror realm")
      else if p.roles.contains("platform_admin") then None
      else Some(s"$NotInstallationOwner: platform_admin is required")
    }

  /** The realm role that lets an operator of a brand manage its public API's access keys (spec 016 FR-015). */
  val AccessKeysRole = "api_keys"

  /**
   * An operator of this brand holding the access keys permission, or a platform administrator (spec 016 FR-015). A
   * public API caller is admitted by its access key in the public API's own handler, never by an ACL (spec 016
   * research R3), so there is no route class for it here.
   */
  def accessKeys(slug: String, authenticate: => Acl = Oidc.authenticate()): Acl =
    operatorHolding(slug, AccessKeysRole, "platform_admin")(authenticate)

  /**
   * Any service of this project, by its identity and with no token. Spec 034 FR-011: a route names
   * its callers instead ([[serviceOf]], [[granted]], [[serviceNamed]]); this goes once no service uses it.
   */
  @deprecated("spec 034 FR-011: name the callers (serviceOf, granted, serviceNamed with names)", "0.2.0")
  def service(grantedRoute: Option[GrantTarget.Route] = None): Acl =
    val matchers: Vector[CallerMatcher] = Callers.anyInProject +: granteesOf(grantedRoute.toVector).map((project, name) => Callers.service(project, name))
    Acl.allowCallers(matchers.head, matchers.tail*)

  /** The callers a brand's grants name on these routes (Layout.BrandGrantsMade, or the grants given). */
  private def granteesOf(routes: Vector[GrantTarget.Route], grants: Vector[Layout.Grant] = Layout.BrandGrantsMade): Vector[(String, String)] =
    routes.flatMap(route => grants.collect { case Layout.Grant(principal, `route`) => Layout.grantedCaller(principal) }.flatten)

  /**
   * Named services of this project, by their identity and with no token: a service route served to
   * its callers and no other (spec 008, contracts/routes.md's service endpoint). Each name must be a
   * service of a module (spec 034 FR-011), so a misspelt or retired name fails the service's start.
   */
  def serviceOf(name: String, more: String*): Acl =
    (name +: more).foreach(requireService)
    Acl.allowCallers(Callers.service(name), more.map(Callers.service)*)

  private def requireService(name: String): Unit =
    require(Layout.Services.contains(name), s"$name is no service of a module (modules/*/module.json): a route names only services that exist")

  /**
   * A route a brand grants (spec 001 FR-016): exactly the route's grantees from the grants contract,
   * and any services of this project named beside them (spec 034 FR-011). ankka 040's
   * `Callers.granted` will replace the named list.
   */
  def granted(route: GrantTarget.Route, inProject: String*): Acl =
    inProject.foreach(requireService)
    val matchers: Vector[CallerMatcher] =
      inProject.toVector.map(Callers.service) ++ granteesOf(Vector(route)).map((project, name) => Callers.service(project, name))
    if matchers.isEmpty then Acl.DenyAll else Acl.allowCallers(matchers.head, matchers.tail*)

  /**
   * `players` of this brand project: the erasure and export routes every brand service serves it
   * (spec 008 FR-038, FR-040). Layout's erasure grant names the same principal.
   */
  val playersOnly: Acl = serviceOf("players")

  /**
   * The service class as an authenticating ACL, for a route whose handler needs the caller's name:
   * the owner of a non-player account is the service principal that first moved it (spec 022 FR-006).
   * It admits exactly whom `service` admits — another service of `project`, and for a granted route
   * that route's grantees — and the principal it yields is `service:<project>/<name>`. Outside a
   * cluster every caller is local and admitted as `local`, as `Acl.allowCallers` admits it. The
   * project is named because an authenticating ACL is not told the service's own.
   */
  /**
   * The named services of `project` and a granted route's grantees, as an authenticating ACL whose
   * principal is `service:<project>/<name>` (spec 034 FR-011). `names` may be empty only for a
   * granted route. Outside a cluster every caller is local and admitted as `local`.
   */
  def serviceNamed(project: String, names: Set[String]): Acl =
    serviceNamed(project, names, None, Layout.BrandGrantsMade)

  def serviceNamed(project: String, names: Set[String], grantedRoute: Option[GrantTarget.Route]): Acl =
    serviceNamed(project, names, grantedRoute, Layout.BrandGrantsMade)

  /** As above, with the grants given: the modules' grants in a service, any list in a test. */
  def serviceNamed(project: String, names: Set[String], grantedRoute: Option[GrantTarget.Route], grants: Vector[Layout.Grant]): Acl =
    require(names.nonEmpty || grantedRoute.nonEmpty, "a route admitting services by identity names them, or is granted")
    byIdentity(project, names, grantedRoute, grants)

  /**
   * The services of `project` that `names` holds, and the route's grantees. Names are not checked against the modules here: the house provider's
   * games are named by its installation, not by a module.
   */
  private def byIdentity(project: String, names: Set[String], grantedRoute: Option[GrantTarget.Route], grants: Vector[Layout.Grant]): Acl =
    val grantees: Set[(String, String)] = granteesOf(grantedRoute.toVector, grants).toSet
    Acl.Authenticate { (context: RequestContext) =>
      context.caller match
        case Caller.Service(`project`, name) if names(name) => AuthDecision.Allow(Principal(s"service:$project/$name"))
        case Caller.Service(p, name) if grantees((p, name)) => AuthDecision.Allow(Principal(s"service:$p/$name"))
        case Caller.Local                                   => AuthDecision.Allow(Principal("local"))
        case _                                              => AuthDecision.Forbidden("not permitted by this endpoint's acl")
    }

  /** The routes a brand grants, each with the ACL that admits exactly its grantees. */
  def granted(service: String): Vector[(GrantTarget.Route, Acl)] =
    Layout.BrandGrantsMade.collect { case Layout.Grant(_, r @ GrantTarget.Route(`service`, _, _)) => r }.distinct
      .map(r => r -> Routes.granted(r))

  /**
   * A machine registered on an organization (ankka 040) that a grant names on this route: the
   * seventh route class (spec 012 FR-020, research R14). Built from `Callers.granted`, because a
   * route is grantable only when its ACL names it and ankka checks grants only there. A service of
   * another project holding a grant would pass this too, so the handler holds the caller to a
   * machine with `machineCaller`; which machine a route serves is the handler's to check as well.
   */
  val machine: Acl = Acl.allowCallers(Callers.granted)

  /**
   * The machine behind a request `machine` admitted: `Some((organization, name))` for a machine,
   * `None` for a local run (no certificate, no token, every caller admitted), and a 403
   * `not_machine` for anything else.
   */
  def machineCaller(caller: Caller): Either[HttpProblem, Option[(String, String)]] = caller match
    case Caller.Machine(organization, name) => Right(Some(organization -> name))
    case Caller.Local                       => Right(None)
    case _                                  => Left(HttpProblem.forbidden(s"${Refusal.NotMachine}: only a registered machine reads this route"))

  /** A route's `{brand}` must be this project's (FR-005): a 404 naming the brand it serves. */
  def brandSegment(slug: String, segment: String): Either[HttpProblem, String] =
    if segment == slug then Right(segment) else Left(HttpProblem.notFound(s"${Refusal.WrongBrand}: this is brand $slug"))

  /** The realm a verified token came from: the last segment of its issuer. */
  def realmOf(p: Principal): Option[String] =
    p.claims.get("iss").map(_.stripSuffix("/")).map(_.split('/').last)

  private def refine(base: Acl)(refuse: Principal => Option[String]): Acl =
    decideAllowed(base)((allowed, principal) => refuse(principal).fold(allowed)(AuthDecision.Forbidden(_)))

  /** `base`'s decision, with what an admitted principal gets decided by `decide`; every other decision as `base` made it. */
  private def decideAllowed(base: Acl)(decide: (AuthDecision.Allow, Principal) => AuthDecision): Acl =
    base match
      case Acl.Authenticate(authenticate) =>
        Acl.Authenticate { (context: RequestContext) =>
          authenticate(context) match
            case allowed @ AuthDecision.Allow(principal) => decide(allowed, principal)
            case other                                   => other
        }
      case other => throw IllegalArgumentException(s"a signed-in route needs an authenticating ACL, not $other")
