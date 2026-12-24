# AutoCockpit

An Android Automotive head-unit app in Kotlin: a media browser, a vehicle screen fed by
`CarPropertyManager`, and an OpenGL ES speed gauge inside Jetpack Compose. A phone can hand over its
driver profile and media queue over Bluetooth LE with a chunked, resumable protocol.

Tested on the Android Automotive 13 emulator (software graphics) and on the JVM; not run in a car.

![Gauge and vehicle screens on the emulator](docs/cockpit.png)

Both screens read the emulator's car service. For the picture, a speed of 25 m/s was injected with
`cmd car_service`; the emulated car itself stands still.

## Results

**Vehicle data.** `CarServiceTest` changes values in the emulator's car service and checks what the app
receives ([`car_service.jsonl`](results/car_service.jsonl)):

| Car service | App |
|---|---|
| Speed 25 m/s | 90 km/h |
| Battery 75,000 of 150,000 Wh | 50 % |
| Range 120,000 m | 120 km |
| Charge port open, unchanged for 13 s | Open, still live |
| Cabin temperature | Unavailable: only system apps may read or set it |

**Phone handoff.** 2,000 simulated sessions run the real client and server code over a link that loses
chunks, and about a quarter of them are also disconnected once
([`simulation.json`](results/simulation.json)). All 2,000 completed.

| Chunks lost | Retransmits per session, mean / p95 | Recovery after a disconnect, mean / p95 |
|---:|---:|---:|
| 0 % | 1.4 / 4 | 502 / 711 ms |
| 1 % | 3.0 / 9 | 496 / 709 ms |
| 5 % | 8.8 / 20 | 486 / 707 ms |
| 10 % | 17.4 / 38 | 508 / 737 ms |

Times are on a simulated clock and mostly show the 500 ms first retry delay, not radio behaviour.

**Gauge.** 302 frames on the emulator's gauge screen were all on time at 60 Hz
([`frame_metrics.json`](results/frame_metrics.json)). Drawing a 1024×1024 frame offscreen takes 1.2 ms
in software ([`gauge_egl_benchmark_device.json`](results/gauge_egl_benchmark_device.json)). Neither
says how a head unit's GPU would do.

**Tests.** 239 JVM tests ([`unit_tests.json`](results/unit_tests.json)) and 14 on the emulator
([`instrumented_tests.json`](results/instrumented_tests.json)) pass.

## What is and isn't tested

| Part | Tested with |
|---|---|
| Vehicle properties, units, permissions, unchanged values | The emulator's car service |
| Gauge | Pixels of offscreen frames, and frame times on the emulator |
| Media browser and playback | Robolectric and the emulator, with a made-up catalogue and synthesized tones |
| Handoff protocol | JVM tests and simulation |
| Handoff over a real Bluetooth link | **Not tested** |
| A real car or head unit | **Not tested** |

## How it works

| Module | Contents |
|---|---|
| `core` | Plain Kotlin without Android: handoff codec, chunking, client and server, link states, signal health, playback, simulation |
| `gauge` | Gauge geometry, OpenGL ES renderer, frame timing |
| `app` | Screens, media service, car gateway, Bluetooth |

A signal is live, last known or unavailable depending on the age of its last sample. The car reports
some properties only when they change, so the app also reads those once a second; otherwise a closed
charge port would look like a lost signal. Without a car service the app uses a built-in feed and says
so on the vehicle screen.

The handoff format is in [`docs/HANDOFF_PROTOCOL.md`](docs/HANDOFF_PROTOCOL.md), the test layers in
[`docs/TESTING.md`](docs/TESTING.md).

## How to run

You need JDK 17 and an Android SDK with platform 34.

```bash
./gradlew :core:test :gauge:test :app:testDebugUnitTest lint spotlessCheck assembleDebug
./gradlew :core:run --args="simulate --sessions 500 --seed 42 --out results/simulation.json"
bash tools/emulator.sh    # installs the automotive image if needed and runs the emulator tests
```

To change a value while the app is open:

```bash
adb shell cmd car_service set-property-value 0x11600308 0 120000    # range, in metres
```

## What I learned

- My car gateway compiled, started without errors and showed nothing: speed and energy need a
  permission the app never asked for, and I had swallowed the failure.
- Units and clocks are part of an interface. The car sends m/s, Wh, metres and nanoseconds since boot;
  I had shown them as km/h, percent, kilometres and wall-clock milliseconds.
- "No new value" means different things for a speed and a charge port. One is a fault, the other is
  normal.
- Checking that a shader compiles says little about the picture. My gauge was upside down with stray
  lines across it while every test passed; now tests look at the pixels.

## Limitations

- An ordinary app cannot read or set the cabin temperature, so that control only works with the built-in
  feed.
- The Bluetooth link needs no pairing or authentication: any device nearby could send a handoff.
- The gauge's scale is fixed at 0–180 km/h.
