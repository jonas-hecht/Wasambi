
A FOSS Casambi Android App

Wasambi stands for "Working Casambi", because the original app works like shit

## Features

- Finds all Casambi networks in reach and lists the lights in them
- Switches lights on and off and changes brightness, color, color temperature and white level

The network password is only needed once per network. It is exchanged for the network configuration
in the Casambi cloud and not stored. After that, Wasambi talks to the lights via Bluetooth only and
works without an internet connection. To load changes that were made with the original app (like new
or renamed lights), choose "Forget network" in the menu and log in again.

Only "Evolution" networks are supported, not "Classic" ones.

## Development

`./gradlew :app:installDebug` installs the app, `./gradlew :app:testDebugUnitTest` runs the tests.

- `casambi`: protocol, cloud access and Bluetooth connection
- `ui`: the Compose user interface

## License

Wasambi is licensed under the [Mozilla Public License 2.0](LICENSE).

The protocol implementation is based on [casambi-bt](https://github.com/lkempf/casambi-bt) by lkempf,
which is licensed under the [Apache License 2.0](LICENSES/Apache-2.0.txt). It was rewritten in Kotlin
and modified.

Wasambi is not affiliated with Casambi Technologies.
