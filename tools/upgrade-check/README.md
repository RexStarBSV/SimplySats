# upgrade-check

`upgrade-check.sh` checks an update on a prepared test phone with `adb`: it installs build B over the installed build with
`adb install -r`, checks what survived, then checks that a downgrade and a build with another signature are refused.
The preparation, the build recipe and the checklist are in [Device checks](../../docs/reference/device-checks.md#update-and-migration-check).

Rules: test phones only, through the computer they are plugged into. The script asks for the phone's model before it runs anything,
refuses unless airplane mode is on and Wi-Fi, Bluetooth and location are off, works on one package only, never uninstalls or clears
anything, never takes a screenshot, and reads only SimplySats's own windows (when it is in front) and its own crash lines. It turns
no radio on; the funding and proving of the test wallet is done beforehand in a window the person running it has allowed.
