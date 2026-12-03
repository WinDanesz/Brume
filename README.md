# Brume

Volumetric mist for Minecraft 1.12.2. Chosen biomes get banks of mist that sit low over the ground and water, thin
out with height and drift slowly. The mist is drawn as a volume, so blocks stand in it and you can see it from
outside the biome.

Each fog is a JSON profile that players and modpack makers can edit, and other mods can add their own. Brume ships
two: low mist over swamps, and morning fog in the extreme hills that clears by about 8 am.

Brume is client-only and isn't needed on servers.

## Requirements

- Minecraft Forge 1.12.2
- A graphics card with OpenGL 3.0, and Minecraft's framebuffers on (`fboEnable:true` in `options.txt`, the default)

If the graphics card can't run it, Brume turns itself off and `/brume info` says why. It also switches off while an
OptiFine shader pack or OptiFine's Fast Render is on.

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
| `biomes` | none | Biome IDs (`modid:biome`), `type:NAME` for every biome of a Forge biome dictionary type, such as `type:SWAMP` or `type:SPOOKY`, or `*` for every biome. |
| `dimensions` | every dimension | Dimension IDs the profile works in, such as `[0]`. |
| `color` | `#A8A8B0` | Mist colour in full daylight, as `#RRGGBB`. |
| `night_color` | 15% of `color` | Mist colour at midnight. It blends between the two with the daylight. |
| `density` | `0.1` | How thick the mist is inside a bank. Around 0.05 is a light haze, 0.15 is thick. At most 0.5. |
| `haze` | `0.35` | How much mist is left between the banks, from 0 (clear gaps, very patchy) to 1 (an even blanket). |
| `height_mode` | `fixed` | `fixed`: the mist stands `height` blocks above the ground or water. `canopy`: it also reaches up to the treetops, for forests. `absolute`: it fills everything below `top_y`, evenly instead of thinning with height. `cave`: it lies `height` blocks deep on the floor of caves, for cave biomes. |
| `height` | `12` | Blocks of mist above the ground, water or cave floor, from 1 to 64. For `fixed`, `canopy` and `cave`. |
| `top_y` | none | The Y level the mist reaches. Needed for `absolute`. |
| `rain_multiplier` | `1` | Density multiplier in full rain. 1.5 makes rain 50% foggier. |
| `dawn_multiplier` | `1` | Density multiplier at sunrise, fading out over about a minute and a half either side. |
| `time_curve` | none | Density multipliers by time of day, as `{"ticks": multiplier}`. See below. |
| `sun_glow` | `0.4` | How much the mist lights up toward the sun, and more faintly the moon, from 0 to 2. Strongest at sunrise and sunset. |
| `stages` | none | GameStages stages. The mist only shows while the player has at least one of them. See below. |
| `not_stages` | none | GameStages stages. The mist is hidden while the player has any of them. |
| `seasons` | every season | Serene Seasons seasons the profile shows in, such as `["autumn"]`. See below. |
| `season_multiplier` | none | Density multipliers by season, as `{"season": multiplier}`. See below. |

### Time of day

`time_curve` sets how thick the mist is through the day, in ticks: 0 is morning, 6000 noon, 12000 dusk and 18000
midnight, the same numbers `/time set` uses. Between two points the thickness eases from one to the other, and after
the last point of the day it eases back round to the first. This mist only comes out at night:

```json
"time_curve": {"6000": 0, "12000": 0, "15000": 1, "22000": 1}
```

It multiplies with `dawn_multiplier` and `rain_multiplier`.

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

### Overlaps

When several profiles name the same biome, one that names it by ID wins over one that matches it by type, which
wins over one that uses `*`. Among equals, the first file in alphabetical order wins. `/brume info` tells you which profile applies where you stand.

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
| GameStages Integration | `true` | Lets profiles use `stages` and `not_stages`. Off, the player counts as having no stages. |
| Serene Seasons Integration | `true` | Lets profiles use `seasons` and `season_multiplier`. Off, both are ignored. |

## Commands

- `/brume reload` re-reads every profile.
- `/brume info` shows your biome, the profile that applies to it, any profiles held back by stages or the season,
  the current season, and whether Brume is drawing.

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
