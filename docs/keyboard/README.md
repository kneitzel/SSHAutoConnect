# Separate local input from target layout

[Operate the WeirdX process](../private-display/README.md) · [Handbook](../README.md) · [Connect an RDP or VNC desktop](../desktop/README.md)

## Procedure
<!-- doc: id=keyboard.use kind=task audience=user,developer -->
<!-- relates: KEYS-01 KEYS-02 KEYS-03 -->

Set the actual input source under **Application settings**. For a Windows desktop select the layout installed on the target. For integrated X11 select the virtual map. For a shell decide whether Option should produce text or a Meta prefix. Preview a rule before applying it globally.

For example, Option+L → @ requests text. Option+L → Shift+2 requests specific keys, which can produce another character under a different layout. An endpoint can inherit the global default, select another set or use built-in behavior. Open a new session to pick up a saved change.

## Functional specification

| ID | Starting state and action | Observable result |
| --- | --- | --- |
| KEYS-01 | Deliver composed input followed by the corresponding typed event. | The committed sequence appears only once. |
| KEYS-02 | Hold a modifier across translated keys and lose focus. | The test releases the held keys and modifier in the expected order. |
| KEYS-03 | Use Option+L with Unicode available, then force target keys on German and US Windows layouts. | The Unicode path sends @. Target-key paths use distinct German and US key sequences. |

## Implementation
<!-- doc: id=keyboard.design kind=implementation audience=developer -->
<!-- relates: KEYS-01 KEYS-02 KEYS-03 -->

[AppConfig 48-55](../../src/main/java/de/kneitzel/model/AppConfig.java#L48-L55) resolves rule-set identity. [SessionKeyboard 120-246](../../src/main/java/de/kneitzel/input/SessionKeyboard.java#L120-L246) tracks physical and translated events and clears held state. [CommittedText](../../src/main/java/de/kneitzel/input/CommittedText.java) handles finalized text. [KeyboardRulePreview](../../src/main/java/de/kneitzel/ui/KeyboardRulePreview.java) presents destination-specific choices. [RdpKeyboard 74-99](../../src/main/java/de/kneitzel/ui/RdpKeyboard.java#L74-L99) distinguishes Unicode output from target keys. The VNC path sends keysyms whose interpretation depends on the server.

## Operations
<!-- doc: id=keyboard.ops kind=troubleshooting audience=operator,developer -->
<!-- relates: KEYS-01 KEYS-02 KEYS-03 -->

If one character appears twice, compare typed and composition events. If modifiers appear stuck, release focus and try again with built-in rules. If only target keys fail, confirm that the remote desktop layout still matches the tab. Hardware and input methods differ, so repeat with the user's active layout before declaring a regression.

## Verification by rule

| Rule | Source | Check and remaining work |
| --- | --- | --- |
| KEYS-01 | [SessionKeyboard 196-246](../../src/main/java/de/kneitzel/input/SessionKeyboard.java#L196-L246) | [SessionKeyboardTest 25-42](../../src/test/java/de/kneitzel/input/SessionKeyboardTest.java#L25-L42) · Complete |
| KEYS-02 | [SessionKeyboard 176-232](../../src/main/java/de/kneitzel/input/SessionKeyboard.java#L176-L232) | [SessionKeyboardTest 78-88](../../src/test/java/de/kneitzel/input/SessionKeyboardTest.java#L78-L88) · Complete |
| KEYS-03 | [RdpKeyboard 74-99](../../src/main/java/de/kneitzel/ui/RdpKeyboard.java#L74-L99) | [RdpKeyboardTest 55-78](../../src/test/java/de/kneitzel/ui/RdpKeyboardTest.java#L55-L78) · Complete |

[Return to the handbook](../README.md)
