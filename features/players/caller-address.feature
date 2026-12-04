Feature: A caller's address is the one the platform's edge saw
  Where a player registers and signs in from decides what they may do. The address used is the one
  the platform's edge saw for the request, never one the caller wrote into it.

  Background:
    Given brand "goldvibe"

  Scenario: a test address sent to an installation that takes real money is ignored
    Given an installation that takes real money
    When a caller sends a test address with a request
    Then the caller's address is the one the platform's edge saw

  Scenario: a test address sent to an installation marked for tests is the caller's address
    Given an installation marked for tests
    When a caller sends a test address with a request
    Then the caller's address is the test address

  Scenario: a request forwarded through several hops is read at the entry the platform's edge added
    Given a request whose forwarded addresses begin with one the caller wrote
    When the caller's address is read
    Then it is the entry the platform's edge added

  Scenario Outline: a forged forwarded address does not change the country a player is judged by
    Given a caller in a country the brand does not allow
    When they <act> with a forged forwarded address in a country the brand allows
    Then the country used is that of the address the platform's edge saw

    Examples:
      | act                   |
      | register              |
      | sign in               |
      | ask where they are    |

  Scenario Outline: an address the player site states is believed, and the same statement from any other caller is not
    Given a request stating the visitor's address
    When it arrives from <caller>
    Then the caller's address is <address>

    Examples:
      | caller                         | address                              |
      | the brand's player site        | the stated address                   |
      | a caller outside the brand     | the one the platform's edge saw      |
      | another part of the brand      | the one the platform's edge saw      |
