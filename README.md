# Beads

Prayer beads for the Light Phone III. Each turn of the scroll wheel slides one bead under your thumb with a light tap from the motor, and the marker bead between sets lands with a heavier pulse, so you can count with your eyes closed.

<p align="center">
  <img src="screenshots/tasbih.png" width="240" alt="Tasbih in the Classic style, 3 of 33, Subhan Allah">
  <img src="screenshots/hundred.png" width="240" alt="Count to a hundred in the Onyx style, 47 of 100">
  <img src="screenshots/settings.png" width="240" alt="Settings: tactile strength and counters">
</p>

- **Counters:** Tasbih after prayer (33 Subhan Allah, 33 Alhamdulillah, 34 Allahu akbar) or a plain hundred, plus any you make. The bottom-left button switches strand; every fifth bead carries its number as it goes by.
- **Counting:** turn the wheel, tap the screen, or slide the beads down with a finger. Turning back (or volume down) takes a bead off if you slip.
- **Styles:** the button at the top right switches the beads between Classic, Pearl, Onyx and Wood.
- **By feel:** press the wheel to hide the number. A short tap for each bead, a double pulse at each marker bead, a long one at the end.
- **Settings** (top left): the tick's strength (off, light, medium, strong), your counters, in the order you drag them to. Open one to change its rounds, or **ADD COUNTER** to make your own, adding rounds with **ADD** (say 10, 10 and 15).
- Your place is saved, so closing the tool or a call never loses the count. **RESET** starts the strand again.

## Privacy

No account, no tracking, no analytics, no ads and no network access. The only permission is vibration. Your count stays on the phone.

## License

MIT, see `LICENSE`.

## Build

This repo holds only the `tool/` module. Copy it into a checkout of [light-sdk](https://github.com/lightphone/light-sdk), replacing its `tool/`, then:

```sh
./gradlew :tool:testDebugUnitTest :tool:assembleRelease
```
