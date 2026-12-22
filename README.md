# Brume

Volumetric mist for Minecraft 1.12.2. Chosen biomes get banks of mist that sit low over the ground and water, thin
out with height and drift slowly. The mist is drawn as a volume, so blocks stand in it and you can see it from
outside the biome.

Each fog is a JSON profile that players and modpack makers can edit, and other mods can add their own. Brume ships
six: low mist over swamps, morning fog in the extreme hills that clears by about 8 am, a foggy morning that
comes to plains, forests and rivers, modded ones included, on about one day in five, a sandstorm that sweeps
the deserts on about one day in seven, storm banks that roll over the oceans in rain and thunder, and a
snowstorm that blows across the ice plains on about one day in seven. With Hyxcate installed, its moons and
eclipses bring fogs of their own too.

Over the oceans, swells, sun glints and surf play across the water, with foam in storms and spray hanging over the
shore. The water itself stays flat.

Brume works on the client alone. On a server it can also put fog over any area by command, and give players the
potion effects of the fog they stand in.

## Requirements

- Minecraft Forge 1.12.2
- A graphics card with OpenGL 3.0, and Minecraft's framebuffers on (`fboEnable:true` in `options.txt`, the default)

If the graphics card can't run it, Brume turns itself off and `/brume info` says why. With OptiFine it also switches
off while any of these is on:

- A shader pack. Set Shaders to `OFF`: `(internal)` is OptiFine's built-in shader pack, so it counts as one.
- Fast Render, in Video Settings > Performance.
- Antialiasing, in Video Settings > Quality. OptiFine only applies a change to it after a restart.

## Fog profiles

Profiles live in `config/brume/profiles/`, one `.json` file each. Brume writes its defaults there on first launch,
plus any profiles other mods send it. Edit them and run `/brume reload` in game to apply the changes.

A deleted default comes back on the next launch. To turn one off, set `"enabled": false` instead.

```json
{
  "biomes": ["minecraft:swampland", "minecraft:mutated_swampland", "type:SWAMP"],
  "color": "#99A592",
  "night_color": "#171A16",
  "density": 0.11,
  "haze": 0.35,
  "height_mode": "fixed",
  "height": 13,
  "rain_multiplier": 1.3,
  "dawn_multiplier": 1.5
}
```

| Field | Default | Meaning |
|---|---|---|
| `enabled` | `true` | `false` turns the profile off without deleting it. |
| `priority` | `0` | A whole number. Where several profiles match a biome, the highest wins. See [Overlaps](#overlaps). |
| `biomes` | none | Biome IDs (`modid:biome`), `type:NAME` for every biome of a Forge biome dictionary type, such as `type:SWAMP` or `type:SPOOKY`, or `*` for every biome. |
| `dimensions` | every dimension | Dimension IDs the profile works in, such as `[0]`. |
| `color` | `#A8A8B0` | Mist colour in full daylight, as `#RRGGBB`. |
| `night_color` | 15% of `color` | Mist colour at midnight. It blends between the two with the daylight. |
| `density` | `0.1` | How thick the mist is inside a bank. Around 0.05 is a light haze, 0.15 is thick. At most 0.5. |
| `haze` | `0.35` | How much mist is left between the banks, from 0 (clear gaps, very patchy) to 1 (an even blanket). |
| `height_mode` | `fixed` | `fixed`: the mist stands `height` blocks above the ground or water. `canopy`: it also reaches up to the treetops, for forests. `absolute`: it fills everything below `top_y`, evenly instead of thinning with height. `cave`: it lies `height` blocks deep on the floor of caves, for cave biomes. |
| `height` | `12` | Blocks of mist above the ground, water or cave floor, from 1 to 64. For `fixed`, `canopy` and `cave`. |
| `top_y` | none | The Y level the mist reaches. Needed for `absolute`. |
| `bottom_y` | the ground | The Y level the mist starts at, so it floats with clear air underneath. Only for `absolute`, and must be below `top_y`. |
| `rain_multiplier` | `1` | Density multiplier in full rain. 1.5 makes rain 50% foggier. |
| `thunder_multiplier` | `1` | Density multiplier in a full thunderstorm, on top of `rain_multiplier`. |
| `dawn_multiplier` | `1` | Density multiplier at sunrise, fading out over about a minute and a half either side. |
| `time_curve` | none | Density multipliers by time of day, as `{"ticks": multiplier}`. See below. |
| `chance` | `1` | The share of days the mist comes out on, from 0 to 1. 0.2 is about one day in five. See below. |
| `wind` | `0` | How hard the mist blows, from 0 (it drifts slowly) to 1 (a gale that streaks it past in gusts). See below. |
| `rain_wind` | `wind` | How hard the mist blows in full rain. It eases from `wind` as the rain comes in. |
| `sun_glow` | `0.4` | How much the mist lights up toward the sun, and more faintly the moon, from 0 to 2. Strongest at sunrise and sunset. |
| `stages` | none | GameStages stages. The mist only shows while the player has at least one of them. See below. |
| `not_stages` | none | GameStages stages. The mist is hidden while the player has any of them. |
| `seasons` | every season | Serene Seasons seasons the profile shows in, such as `["autumn"]`. See below. |
| `season_multiplier` | none | Density multipliers by season, as `{"season": multiplier}`. See below. |
| `events` | none | Hyxcate events the profile shows during, such as `["blood_moon"]`. See below. |
| `event_multiplier` | none | Density multipliers while a Hyxcate event runs, as `{"event": multiplier}`. See below. |
| `effects` | none | Potion effects for players in the mist, as `{"potion": level}`, where 0 is level I. See below. |
| `damage` | none | Damage dealt to players in the mist once a second. See below. |
| `affects_mobs` | `false` | `true` gives mobs and animals in the mist the `effects` and `damage` too. See below. |

### Time of day

`time_curve` sets how thick the mist is through the day, in ticks: 0 is morning, 6000 noon, 12000 dusk and 18000
midnight, the same numbers `/time set` uses. Between two points the thickness eases from one to the other, and after
the last point of the day it eases back round to the first. This mist only comes out at night:

```json
"time_curve": {"6000": 0, "12000": 0, "15000": 1, "22000": 1}
```

It multiplies with `dawn_multiplier` and `rain_multiplier`.

### Some days only

With `chance` below 1, the mist only comes out on some days. Each day is rolled once, so everyone on a server sees
the same fog, and the potion effects follow it. A fog day runs from noon to noon, so a fog that comes in at night
lasts into the next morning. Going from a fog day to a clear one, or back, the mist fades over the first minute
after noon.

The built-in `morning_fog` uses it with a `time_curve` for the occasional misty morning:

```json
"chance": 0.2,
"time_curve": {"20000": 0, "22500": 1, "1000": 1, "3000": 0}
```

The roll comes from the day count and the profile's name, so `/time set` picks the days again, and two profiles with
different names have their fog days apart. `/brume info` says whether the fog where you stand comes out today and
tomorrow.

A biome only ever uses one profile, so on the days a profile stays away its biomes have no mist. When a biome matches
an everyday profile and one with a `chance` equally well, both by ID or both by type, the everyday one wins. So
`morning_fog`, which goes by `type:PLAINS`, `type:FOREST` and `type:RIVER`, never takes a modded swampy forest away
from the swamp mist. Forge counts savannas as plains, so they get the foggy mornings too.

### Wind

`wind` blows the mist west in long streaks, with gusts that thicken it for a few seconds and then thin it out
again. Near 1 it races past at about 8 blocks a second; a little, like 0.15, just keeps a mist from sitting still.
With `chance`, this desert gets a sandstorm about one day in ten:

```json
{
  "biomes": ["type:SANDY"],
  "color": "#C9A76B",
  "night_color": "#2A2216",
  "density": 0.2,
  "haze": 0.3,
  "height": 40,
  "wind": 1,
  "chance": 0.1,
  "effects": {"minecraft:slowness": 0}
}
```

With `rain_wind` the wind follows the weather. The built-in `ocean_storm` is a faint haze on clear days that
`rain_multiplier` and `thunder_multiplier` turn into dark banks racing over the water in a storm. Lightning lights
up any mist under an open sky.

```json
"density": 0.004,
"rain_multiplier": 18,
"thunder_multiplier": 1.5,
"wind": 0.1,
"rain_wind": 0.7
```

### Filling to a level

With `"height_mode": "absolute"`, mist fills everything below `top_y`, so valleys fill up and hills poke out of it.
It fills evenly, which makes deep valleys thick fast, so start with a low `density`:

```json
{
  "biomes": ["type:MOUNTAIN"],
  "color": "#D8DCE2",
  "density": 0.04,
  "haze": 0.5,
  "height_mode": "absolute",
  "top_y": 90,
  "time_curve": {"23000": 1.5, "3000": 0.3, "15000": 0.3}
}
```

It works in the Nether too: `minecraft:hell` with `"dimensions": [-1]` and `"top_y": 40` puts a haze over the lava
sea. Without a sky the mist always uses its daytime `color` and ignores the time of day.

Add a `bottom_y` and the mist floats between the two levels instead of reaching down to the ground. This hangs a band of
cloud around the mountains, with clear air below it and the peaks standing out above:

```json
{
  "biomes": ["type:MOUNTAIN"],
  "color": "#E4E7EC",
  "density": 0.05,
  "haze": 0.5,
  "height_mode": "absolute",
  "bottom_y": 100,
  "top_y": 115
}
```

Where the ground rises into the band, the mist lies on the slope. `effects` and `damage` only reach players inside the
band, not those below it.

### Caves

With `"height_mode": "cave"`, the mist lies on cave floors instead of the surface. It is meant for cave biomes from
mods built on [Biomes Below API](https://github.com/WinDanesz/BiomesBelowAPI), which report a cave biome for the
blocks of a cave below the surface biome. Brume reads the biome at your height, so stacked cave biomes each get
their own mist.

Cave mist takes the light where it lies: bright near torches and lava, a faint haze in the dark. Weather, time of
day, `night_color`, `time_curve` and `sun_glow` don't affect it.

Brume ships no cave profile. Name a cave biome by its ID to give it mist, or use `type:CAVE` for every biome Biomes
Below API makes:

```json
{
  "biomes": ["sisyphus:lush_caves"],
  "color": "#A6C79A",
  "density": 0.08,
  "height_mode": "cave",
  "height": 6
}
```

### Whole dimensions

`"biomes": ["*"]` matches every biome, so together with `dimensions` it covers a whole dimension. This lays low
mist over every biome of the Twilight Forest (dimension 7 by default):

```json
{
  "biomes": ["*"],
  "dimensions": [7],
  "color": "#A9B8A4",
  "density": 0.07,
  "height_mode": "canopy",
  "height": 8
}
```

Profiles that name a biome by ID or type still win over `*` where they apply, so you can give a dimension one fog
and single out a few of its biomes for another.

### Game stages

With [GameStages](https://www.curseforge.com/minecraft/mc-mods/game-stages) installed, a profile can depend on
the player's progress. `stages` shows the mist only once the player has one of the listed stages, and `not_stages`
hides it once they have any of its stages. This moor mist rolls in with the second act and lifts for good once the
player cleanses it:

```json
{
  "biomes": ["yourmod:haunted_moor"],
  "color": "#8A9098",
  "density": 0.12,
  "stages": ["act_two", "act_three"],
  "not_stages": ["moor_cleansed"]
}
```

Brume checks the player's stages about once a second, so the mist changes within a second of a stage being
added or removed. While a profile is held back, the next profile that matches the biome takes its place, and
`/brume info` lists the held-back profiles where you stand. Without GameStages, or with GameStages Integration
turned off, the player counts as having no stages.

### Seasons

With [Serene Seasons](https://www.curseforge.com/minecraft/mc-mods/serene-seasons) installed, a profile can follow
the year. `season_multiplier` thickens or thins the mist by season, easing smoothly from one to the next, and a
season you leave out stays at 1. This swamp mist is thickest in autumn and thin in summer:

```json
"season_multiplier": {"summer": 0.5, "autumn": 1.6, "winter": 1.2}
```

The built-in profiles follow the year too: the swamp mist is thickest in autumn, the extreme hills
morning fog is thickest in autumn and winter and rare in summer, the occasional foggy morning is thickest in
autumn and thinner in summer, and the snowstorm is fiercer in winter and weaker in summer. Profiles already in `config/brume/profiles/` keep
their old settings until you delete them, so Brume writes the new defaults.

`seasons` shows the profile only in the listed seasons. While it is held back, the next profile that matches the
biome takes its place, so an autumn-only swamp profile can take over from the usual one for a season:

```json
{
  "biomes": ["type:SWAMP"],
  "seasons": ["autumn"],
  "color": "#A08A6A",
  "density": 0.14
}
```

Both take `spring`, `summer`, `autumn` and `winter`, or a part of one such as `early_autumn`, `mid_autumn` or
`late_autumn`. For biomes that Serene Seasons gives tropical seasons, use `wet` and `dry`, or `early_wet` to
`late_dry`. A `season_multiplier` can't mix the two, so give tropical biomes their own profile. Seasons don't
affect `cave` profiles.

In dimensions where Serene Seasons has no seasons, or without the mod or with Serene Seasons Integration turned off,
both fields are ignored and the profile shows all year.

### Hyxcate events

With Hyxcate installed, a profile can follow its lunar and solar events: `full_moon`, `blue_moon`, `blood_moon`,
`star_shower`, `red_giant` and `grim_eclipse`. Ellpeck's original Nyx, which has the same mod ID, doesn't count.

`events` shows the profile only while one of the listed events runs. It fades in over about five seconds when the
event starts and out again when it ends, and while it shows it wins over every other profile that matches the biome
just as well. This lays a red mist over every biome during a blood moon:

```json
{
  "biomes": ["*"],
  "events": ["blood_moon"],
  "priority": 1,
  "color": "#A8433A",
  "night_color": "#3D0F0C",
  "density": 0.09,
  "height": 10
}
```

The `priority` lets it win over profiles that name a biome by ID or type, which would otherwise beat `*`. Leave it
out, and the event fog only covers biomes that have no fog of their own.

`event_multiplier` thickens or thins a profile's mist while an event runs, easing in and out the same way. Several
running events multiply together. This swamp mist doubles under a blood moon and thins under a full moon:

```json
"event_multiplier": {"blood_moon": 2, "full_moon": 0.6}
```

Brume ships a profile for each event, written to `config/brume/profiles/` only when Hyxcate is installed. The full
moon brings a pale low mist where a biome has no fog of its own; the other five cover every biome while they run.
`/brume info` lists the events running now.

Unlike seasons, an event profile stays hidden when no event runs, in dimensions Hyxcate leaves alone, and without
Hyxcate or with Hyxcate Integration turned off. `event_multiplier` is then ignored.

### Effects

`effects` gives players standing in the mist potion effects, which makes a fog more than a look: a toxic swamp, a
thin-aired peak, a choking planet. Each potion ID maps to its level, where 0 is level I:

```json
"effects": {"minecraft:slowness": 1, "minecraft:mining_fatigue": 0, "minecraft:wither": 0}
```

Any potion works, including other mods' potions. Effects last about four seconds after you leave the mist, and
don't replace a stronger effect of the same potion you already have. Instant ones such as `minecraft:instant_damage`
hit once a second. A modded instant potion that can't work without a source is skipped after its first error,
which goes to the log. Effects stop where the mist does: above its top, under a roof or down a cave for surface
fog, and out in the open for `cave` fog. Mist that the time of day, the season or rain has thinned to nothing gives
none, and stages, `seasons` and `events` hold effects back along with the mist. The same goes for `damage`, below.

`damage` hurts players in the mist once a second. `amount` is in half-hearts:

```json
"damage": {"amount": 2, "type": "acid", "bypasses_armor": true, "death_message": "%1$s dissolved in the fog"}
```

`type` can be one of vanilla's damage types, which then works exactly like vanilla's: `inFire`, `onFire`, `lava`,
`hotFloor`, `lightningBolt`, `inWall`, `cramming`, `drown`, `starve`, `cactus`, `fall`, `flyIntoWall`,
`outOfWorld`, `generic`, `magic`, `wither`, `anvil`, `fallingBlock`, `dragonBreath` or `fireworks`. Fire
Resistance blocks `onFire`, armour doesn't stop `magic`, and so on. Any other name makes a type of your own, by
default `brume_fog`, and these fields decide how it behaves:

| Field | Default | Meaning |
|---|---|---|
| `bypasses_armor` | `false` | Armour doesn't reduce it. |
| `fire` | `false` | Counts as fire: Fire Resistance blocks it and Fire Protection reduces it. |
| `magic` | `false` | Counts as magic, which witches resist. |
| `absolute` | `false` | Resistance and Protection don't reduce it either. |
| `death_message` | none | The death message, with `%1$s` for the player's name. It can also be a translation key. Without one, the death message is the lang entry `death.attack.<type>`. |

A type with the same name as another mod's damage type usually counts as that mod's damage, and uses its death
message.

Effects are worked out by the server from its own copy of the profiles, so players can't edit them away. In single
player that is the same folder. On a dedicated server Brume has to be installed on the server, and the server's
`config/brume/profiles/` decides the effects while each player's own profiles decide what they see, so keep the
two the same. `/brume reload` only reloads what you see; `/brume area reload` reloads the server's profiles and
their effects, in single player too. Players without Brume, and players in creative or spectator mode, get no
effects or damage. Fog Effects in the settings turns both off.

Effects and damage are for players only, unless the profile sets `"affects_mobs": true`. Then mobs, animals and
villagers in the mist get them as well, by the same rules. Mobs count as having no stages, so a profile with
`stages` never affects them. Potions work on mobs as they do in vanilla: undead mobs ignore poison and
regeneration, and instant damage heals them. Leave it off for biome profiles where mobs spawn, unless the fog
should thin them out.

### Fog areas

On a server with Brume, operators and command blocks can put a profile's fog over any rectangle, whatever the
biome there. An area reaches from the sky to bedrock: a surface profile fills the surface, and a `cave` profile the
caves below it.

```
/brume area add swamp_camp swamp -120 40 -60 95
```

- `/brume area add <name> <profile> <x1> <z1> <x2> <z2> [dimension]` adds an area, or replaces the one with that
  name. The corners take `~` like other commands. Without a dimension ID, the area goes in the dimension you are in.
- `/brume area remove <name>` removes one.
- `/brume area clear [dimension]` removes all of them, or all of them in one dimension.
- `/brume area list [dimension]` lists them.
- `/brume area reload` re-reads the server's profiles and sends them to every player.

Areas are saved with the world. The profile comes from the server's `config/brume/profiles/`, and the server sends
it to every player with Brume, so players don't need the file. Inside the area it wins over a player's own profile
of the same name. Its `biomes` and `dimensions` don't matter there, but `stages` and `seasons` still hold it back,
and then the next area under it, or the biome's own fog, shows instead. The edges follow a 4 block grid and fade out
over a few blocks.

Players without Brume can still join a server that has it, and see no fog. A server without Brume has no areas.

### Overlaps

When several profiles name the same biome, the one with the highest `priority` wins. Among those, one that names it
by ID wins over one that matches it by type, which wins over one that uses `*`. Among equal matches, a profile with
`events` wins while its event runs, and an everyday profile wins over one with a `chance`. After that, the first file
in alphabetical order wins. A fog area wins over all of
them, and where areas overlap, the one added last wins. `/brume info` tells you which profile applies where you
stand.

## Settings

In Mods > Brume > Config, or `config/Brume.cfg`. If the fog costs too many frames, lower Quality or Fog Distance.

| Setting | Default | Meaning |
|---|---|---|
| Enable Fog | `true` | Turns all of Brume's fog on or off. |
| Quality | `40` | Most samples taken along each view ray, from 8 to 64. Lower is faster but grainier. |
| Fog Distance | `512` | How far away, in blocks, mist is drawn, from 32 to 512. It never goes past the render distance, so the default follows it. |
| Density Scale | `1.0` | Multiplies the thickness of every fog. |
| Patchiness | `1.0` | 0 is an even blanket everywhere, 1 is each profile's own `haze`, 2 is the patchiest. |
| Sun Glow | `1.0` | Multiplies every profile's `sun_glow`. 0 turns the glow off. |
| Sun Haze | `0.25` | A faint glow toward the low sun and moon over distant land, in every biome and without adding any fog. From 0 to 2; 0 turns it off. |
| Sea Effects | `true` | Waves, shore foam and spray over the ocean. Off skips them entirely. |
| Sea Waves | `1.0` | How strong the swells, sun glints, storm foam, surf and spray are, from 0 to 2. They only go on ocean water at sea level. 0 turns them off. |
| Fog Effects | `true` | Gives players the `effects` and `damage` of the fog they stand in, and mobs too where a profile has `affects_mobs`. On a server, the server's setting decides. |
| GameStages Integration | `true` | Lets profiles use `stages` and `not_stages`. Off, the player counts as having no stages. |
| Serene Seasons Integration | `true` | Lets profiles use `seasons` and `season_multiplier`. Off, both are ignored. |
| Hyxcate Integration | `true` | Lets profiles use `events` and `event_multiplier`. Off, no event runs, so profiles with `events` stay hidden. |

## Commands

- `/brume reload` re-reads every profile.
- `/brume info` shows your biome, the profile that applies to it, the fog areas you are in, any profiles held back
  by stages, the season or events, the current season, the running Hyxcate events, and whether Brume is drawing or,
  if not, why.
- `/brume area ...` places fog areas on a server. See [Fog areas](#fog-areas).

## For mod authors

Send a profile over IMC during init. The value is the profile's JSON with an added `"name"`. Brume writes it to
`config/brume/profiles/<your modid>_<name>.json` if that file doesn't exist yet, so players can retune it.

```java
FMLInterModComms.sendMessage("brume", "profile", "{"
        + "\"name\": \"haunted_moor\","
        + "\"biomes\": [\"yourmod:haunted_moor\"],"
        + "\"color\": \"#8A9098\","
        + "\"density\": 0.12"
        + "}");
```

If your mod draws its own fog, check `Loader.isModLoaded("brume")` and switch yours off when Brume is there, so
the mist isn't drawn twice.
