Feature: The simulator's operator side behaves as the game provider's
  A brand's catalogue is seeded from the simulator's list of games; an operator provisions free
  rounds for players through the simulator; a tester spends a free round and the brand sees a
  zero-stake debit followed by a credit.

  Background:
    Given a brand configured with the simulator as its game provider

  Scenario: the simulator's list of games is answered in the provider's shape with the three games the original's stub advertises
    Given the simulator's list of fake games
    When the brand asks for the list of games
    Then it receives games, developers and categories in the game provider's shape
    And the three games the original's stub advertises are among them, with their bonus types, game features and themes

  Scenario: free rounds provisioned on a game the simulator has are stored as one instance per player and answered ok with the instances
    Given a request to provision free rounds on a game the simulator's list has
    When it is received
    Then the simulator stores one instance per player with the count remaining
    And it answers "ok" with the instances

  Scenario: free rounds provisioned on a game the simulator does not have are answered error with unknown game
    Given a request to provision free rounds on a game the simulator's list does not have
    When it is received
    Then it answers "error" with "unknown_game"

  Scenario: a free round spent by a player with an active instance sends a free debit of zero, a free credit of the win and a trailing free credit of zero, and decrements the instance
    Given a player with an active free rounds instance on the session's game
    When the tester spends a free round that wins
    Then the simulator sends a debit of "0.00" of kind "free_debit", then a credit of the win of kind "free_credit", then a credit of "0.00" of kind "free_credit", on the same round
    And the instance is decremented, and marked "finished" at zero

  Scenario: a batch of free rounds spent as one round sends one round for the whole instance and marks it finished
    Given a player with an active free rounds instance of "10" rounds on the session's game
    When the tester spends the instance as one round
    Then the simulator sends one round carrying the batch's win
    And the instance is marked "finished"

  Scenario: a free round's win sent with no debit sends a credit alone on a new round
    Given a player with an active free rounds instance on the session's game
    When the tester sends a free round's win with no debit
    Then the simulator sends a credit of the win on a round with no debit

  Scenario: a free round spent by a player with no active instance is refused and nothing is sent
    Given a player with no active free rounds instance for the session's game
    When the tester spends a free round
    Then the simulator refuses with "no_free_rounds"
    And it sends nothing

  Scenario: an operator cancelling one player's free rounds instance marks it canceled and later spends are refused
    Given a provisioned free rounds instance of a player
    When the operator cancels it
    Then the instance is "canceled"
    And later spends are refused
