# Captain Crew menu design

## Intent

Improve the Crew page inside the Captain's Master Systems Display so it feels like the project's custom bridge interfaces and makes the roster and controls easy to scan. The Captain's console frame, tabs, and other pages remain as they are.

## Goals and constraints

- Use the existing holographic panel, card, typography, and key treatments already used by bridge interfaces.
- Give crew members and pending invitations a clear roster treatment, with online state and role easy to distinguish.
- Group policy toggles and member-management actions in a dedicated controls area; keep the typed player field connected to the existing actions.
- Preserve current server authority, action semantics, confirmation behavior, and raw roster/network contract. This is a client presentation change.
- Fit the existing Crew viewport at small and large GUI sizes without drawing over the tab bar.

## Approaches

- Keep the current text dump and style its existing rows and buttons. This is the smallest change, but leaves the roster difficult to scan and actions crowded.
- Recompose only the Crew page as a roster area plus a management panel, using the existing holographic UI language. This is selected because it addresses both the visual mismatch and the cramped layout without changing the rest of the console or server contract.

## Implementation calls

Parse the existing roster lines into the current ship, crew-member, and invitation sections for presentation only. Render crew entries as compact rows with name, role, and online/offline state; distinguish owned ships and pending invitations with section styling. Place policy controls and the existing typed-player actions in a separate card. Long rosters scroll within their card, and compact-height Crew viewports scroll management controls inside their card so no key overlaps the bottom tabs. Keep button hit behavior and confirmation timing intact, and use the existing crew accent and console chrome.

## Non-goals

No changes to the Captain console's overall layout or other tabs, no protocol or server changes, and no new crew-management capabilities.
