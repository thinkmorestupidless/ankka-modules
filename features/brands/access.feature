Feature: The right person reaches the right brand
  A player reaches only their own brand and their own wallet. An operator reaches the brands their
  roles name. One part of a brand calls another with no sign-in at all. A brand answers for itself
  and for no other brand.

  Scenario Outline: a player who signed in at their brand is served there and refused at another brand
    Given a player of brand "goldvibe" signed in
    When they read their own wallet at brand "<brand>"
    Then they are <outcome>

    Examples:
      | brand    | outcome |
      | goldvibe | served  |
      | spinvibe | refused |

  Scenario: an operator is refused at a brand their roles do not name however they signed in
    Given an operator whose roles name brand "goldvibe" only
    When they act as an operator at brand "spinvibe"
    Then they are refused, however they signed in

  Scenario: one part of a brand is admitted to another by its identity with no sign-in
    Given brand "goldvibe"
    When its game provider places a bet with its wallet
    Then it is admitted by its identity and never signs in

  Scenario: the shared payments is admitted to the deposit the brand allowed it
    Given brand "goldvibe" allows the shared payments to confirm deposits
    When the shared payments confirms a deposit for a player of brand "goldvibe"
    Then it is admitted

  Scenario: the shared payments is refused anything the brand did not allow it
    Given brand "goldvibe" allows the shared payments to confirm deposits
    When the shared payments reads the wallet of a player of brand "goldvibe"
    Then it is refused

  Scenario Outline: a public action is served with no sign-in
    Given brand "goldvibe"
    When a visitor <action> without signing in
    Then they are served

    Examples:
      | action                      |
      | registers                   |
      | lands on an affiliate's link |

  Scenario Outline: a payment provider's webhook is served only when its signature verifies
    Given brand "goldvibe"
    When a payment provider reports a payment outcome with a signature that <verifies>
    Then it is <outcome>

    Examples:
      | verifies        | outcome |
      | verifies        | served  |
      | does not verify | refused |

  Scenario: a registration is reported to the brand's player records and to no other part of the brand
    Given a person registered at brand "goldvibe"
    When the registration is reported to the brand
    Then the brand's player records learn of it, and no other part of the brand is told by the sign-in

  Scenario: a brand refuses to answer about any brand but its own
    Given brand "goldvibe"
    When it is asked about brand "spinvibe"
    Then it refuses, naming "goldvibe" as the brand it serves

  Scenario: one part of a brand is refused by a part that does not name it
    Given brand "goldvibe"
    When a part of it calls a service route of another part that does not name it
    Then it is refused

  Scenario Outline: a part of a brand that faces the internet is refused the wallet's service routes with no sign-in
    Given brand "goldvibe"
    When its <part> calls a service route of its wallet with no sign-in
    Then it is refused

    Examples:
      | part        |
      | player site |
      | backoffice  |

  Scenario: no service route admits a caller for being part of the brand alone
    Given the routes every part of a brand declares
    When they are checked
    Then every service route names the parts it admits

  Scenario: an operators' realm refuses further sign-ins after repeated failures and keeps its record of sign-ins for ninety days
    Given the operators' realm of a new installation
    When one operator's sign-in fails five times in a row
    Then further sign-ins for that operator are refused for a time
    And the realm's record of sign-ins is kept for ninety days

  Scenario: a brand's player realm keeps its record of sign-ins for ninety days
    Given the player realm of a new brand
    When its settings are read
    Then its record of sign-ins is kept for ninety days

  Scenario: a service route nothing calls admits no part of the brand
    Given a service route no part of the brand calls
    When any part of the brand calls it
    Then it is refused

  Scenario: a realm that already exists is brought to the same settings when its brand is next applied, and a second time changes nothing
    Given an operators' realm made before these settings
    When a brand is applied
    Then the realm refuses further sign-ins after repeated failures and keeps its record of sign-ins for ninety days
    And applying the brand again changes nothing in the realm
