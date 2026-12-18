
A FOSS Casambi Android App

Wasambi stands for "Working Casambi", because the original app works like shit

## Features

- Finds all Casambi networks in reach and lists the lights in them
- Switches lights on and off and changes brightness, color, color temperature and white level
- Turns lights on and off on a weekly schedule, optionally brightening them gradually, e.g. to wake up
- Offers a home screen widget with a button for each light

The network password is only needed once per network. It is exchanged for the network configuration
in the Casambi cloud and not stored. After that, Wasambi talks to the lights via Bluetooth only and
works without an internet connection. To load changes that were made with the original app (like new
or renamed lights), choose "Forget network" in the menu and log in again.

Schedules are stored on the phone and not in the lights. Therefore, the phone has to be turned on and
near the light at the scheduled time. The app doesn't have to be open. When a light brightens
gradually, the phone sends each step, so it has to stay near the light until it's done.

The widget shows the last known state of each light. It doesn't notice when a light is switched by
something else while the app is closed, but pressing the button always toggles the actual state.

Only "Evolution" networks are supported, not "Classic" ones.

## Development

`./gradlew :app:installDebug` installs the app, `./gradlew :app:testDebugUnitTest` runs the tests.

- `casambi`: protocol, cloud access and Bluetooth connection
- `schedule`: storage and execution of schedules
- `widget`: the home screen widget
- `ui`: the Compose user interface

## License

Wasambi is licensed under the [Mozilla Public License 2.0](LICENSE).

The protocol implementation is based on [casambi-bt](https://github.com/lkempf/casambi-bt) by lkempf,
which is licensed under the [Apache License 2.0](LICENSES/Apache-2.0.txt). It was rewritten in Kotlin
and modified.

Wasambi is not affiliated with Casambi Technologies.
