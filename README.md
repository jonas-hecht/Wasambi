
A FOSS Casambi Android App

Wasambi stands for "Working Casambi", because the original app works like shit

## Features

- Finds all Casambi networks in reach and lists the lights in them
- Switches lights on and off and changes brightness, color, color temperature and white level
- Turns lights on and off on a weekly schedule, optionally brightening them gradually, e.g. to wake up
- Offers a home screen widget with a button for each light
- Lets lights follow the daylight (human centric lighting)

The network password is only needed once per network. It is exchanged for the network configuration
in the Casambi cloud and not stored. After that, Wasambi talks to the lights via Bluetooth only and
works without an internet connection. To load changes that were made with the original app (like new
or renamed lights), choose "Forget network" in the menu and log in again.

Schedules are stored on the phone and not in the lights. Therefore, the phone has to be turned on and
near the light at the scheduled time. The app doesn't have to be open. When a light brightens
gradually, the phone sends each step, so it has to stay near the light until it's done.

The widget shows the last known state of each light. It doesn't notice when a light is switched by
something else while the app is closed, but pressing the button always toggles the actual state.

With "Follow the daylight", a light's color temperature and brightness change over the day while the
light is on. In the morning they follow the sun: warm (2200 K) and dimmed (40 %) while it's dark,
rising from dawn on to cool (5500 K) and full brightness at the latest at noon. Because these values
depend on the sun and not on the clock, they follow the seasons: on a winter morning the light stays
warm and dim until it gets light outside. In the afternoon and evening they follow the clock
instead, so that an early sunset in winter doesn't make you sleepy: a slow decline from noon to 4000
K and 90 % at 18:00, then warm light (2700 K, 70 %) at 20:00 and the night values at 22:00, which
suits a bedtime around 22:00 to 23:00. The sun is calculated for the main city of the phone's time
zone, or for the phone's location if you turn that on in the settings. Changing a light yourself
pauses it until the light is turned off, no matter if with the app or with a wall switch that cuts
its power. While a light follows the daylight, the app stays connected to it in the background,
which a notification shows. That way, a light that is turned on with a wall switch is adjusted as
soon as the network reports it, as long as the phone is near. When the phone comes back in reach,
the app connects again by itself. An idle connection needs hardly any power, because nothing is sent
until a light changes.

Only "Evolution" networks are supported, not "Classic" ones.

## Development

`./gradlew :app:installDebug` installs the app, `./gradlew :app:testDebugUnitTest` runs the tests.

- `casambi`: protocol, cloud access and Bluetooth connection
- `schedule`: storage and execution of schedules
- `widget`: the home screen widget
- `hcl`: sun position and daylight curve
- `ui`: the Compose user interface

## License

Wasambi is licensed under the [Mozilla Public License 2.0](LICENSE).

`app/src/main/assets/zone.tab` is from the public domain [tz database](https://www.iana.org/time-zones).

The protocol implementation is based on [casambi-bt](https://github.com/lkempf/casambi-bt) by lkempf,
which is licensed under the [Apache License 2.0](LICENSES/Apache-2.0.txt). It was rewritten in Kotlin
and modified.

Wasambi is not affiliated with Casambi Technologies.
