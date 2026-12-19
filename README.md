# Check locations

A GitHub Action that checks your plugin's tiles can be reached in the
[Shortest Path](https://github.com/Skretzo/shortest-path) plugin's world.

It builds a small checker against Shortest Path's own source, so it loads the
map and transports with Shortest Path's own code. It then walks out from
Lumbridge and every teleport, taking every transport, with everything unlocked.

## Usage

```yaml
- uses: osrs-pathfinding/check-locations@v1
  with:
    locations: build/locations.txt
```

## Inputs

| Input | Default | Meaning |
| --- | --- | --- |
| `locations` | required | Path to your locations file. |
| `shortest-path-ref` | latest release | Tag, branch or commit of `Skretzo/shortest-path` to check against. |
| `fail-on` | `unreachable` | `unreachable` fails only on tiles that cannot be reached. `blocked` also fails on blocked tiles. |

## Locations file

One location per line: `x y plane`, then optionally a tab and a label.
`#` starts a comment.

```
# Clue steps
3222 3218 0	Lumbridge
2689 3550 0	Falo the Bard
```

## Results

Each location gets one of three results:

- **reachable**: you can walk or teleport to it.
- **blocked**: the tile itself is blocked (for example under an NPC or object),
  but a tile next to it is reachable. Shortest Path walks to the nearest open
  tile in this case.
- **unreachable**: neither.

The action writes a report to the job summary with a count of each result and
a list of the tiles that fail the check: unreachable tiles, plus blocked ones
when `fail-on` is `blocked`. It also has three outputs: `report` (path to the Markdown report),
`results` (path to a tab-separated file with every location's result) and
`shortest-path-ref` (the version checked).

## Limits

- Sailing your own boat is not included, because Shortest Path does not load
  it from its data files.
- Requirements such as quests, skills and items are ignored.

## Running locally

```bash
git clone https://github.com/Skretzo/shortest-path
./gradlew -PshortestPathDir=shortest-path installDist
build/install/check-locations/bin/check-locations --locations test/sample-locations.txt
```

Needs Java 11.
