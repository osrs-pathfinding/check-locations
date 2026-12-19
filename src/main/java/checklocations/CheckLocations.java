package checklocations;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import shortestpath.WorldPointUtil;
import shortestpath.pathfinder.CollisionMap;
import shortestpath.pathfinder.SplitFlagMap;
import shortestpath.poh.PohService;
import shortestpath.transport.ResourceLoader;
import shortestpath.transport.Transport;

/**
 * Checks that tiles can be reached in Shortest Path's world, with everything unlocked.
 *
 * <p>Loads the map and transports with Shortest Path's own classes, then flood fills from
 * Lumbridge and every teleport, walking and taking every transport.
 */
public final class CheckLocations
{
	enum Status
	{
		REACHABLE, BLOCKED, UNREACHABLE
	}

	static final class Location
	{
		final int line;
		final int x;
		final int y;
		final int plane;
		final String label;
		Status status;

		Location(int line, int x, int y, int plane, String label)
		{
			this.line = line;
			this.x = x;
			this.y = y;
			this.plane = plane;
			this.label = label;
		}

		String tile()
		{
			return x + " " + y + " " + plane;
		}
	}

	private static final int LUMBRIDGE = WorldPointUtil.packWorldPoint(3222, 3218, 0);

	private final CollisionMap map;
	private final Map<Integer, Set<Transport>> transports;
	// One bit per tile, per plane, indexed by (y << 15) | x.
	private final BitSet[] reached = {new BitSet(), new BitSet(), new BitSet(), new BitSet()};

	CheckLocations(CollisionMap map, Map<Integer, Set<Transport>> transports)
	{
		this.map = map;
		this.transports = transports;
	}

	public static void main(String[] args) throws IOException
	{
		Map<String, String> options = parseArgs(args);
		String failOn = options.getOrDefault("fail-on", "unreachable");
		if (!failOn.equals("unreachable") && !failOn.equals("blocked"))
		{
			throw new IllegalArgumentException("--fail-on must be 'unreachable' or 'blocked', not '" + failOn + "'");
		}

		List<Location> locations = readLocations(Paths.get(required(options, "locations")));

		Map<Integer, Set<Transport>> transports = ResourceLoader.transports();
		PohService.remapPohDestinations(transports);
		CheckLocations checker = new CheckLocations(new CollisionMap(SplitFlagMap.fromResources()), transports);
		checker.floodFill();
		for (Location location : locations)
		{
			location.status = checker.classify(location);
		}

		long blocked = locations.stream().filter(l -> l.status == Status.BLOCKED).count();
		long unreachable = locations.stream().filter(l -> l.status == Status.UNREACHABLE).count();
		String report = report(locations, options.getOrDefault("ref", "unknown"), failOn, blocked, unreachable);
		System.out.print(report);
		if (options.containsKey("report"))
		{
			Files.writeString(Paths.get(options.get("report")), report);
		}
		if (options.containsKey("results"))
		{
			Files.writeString(Paths.get(options.get("results")), results(locations));
		}

		boolean failed = unreachable > 0 || (failOn.equals("blocked") && blocked > 0);
		System.exit(failed ? 1 : 0);
	}

	/** Walks from Lumbridge and every teleport destination, taking every transport on the way. */
	void floodFill()
	{
		IntQueue queue = new IntQueue();
		visit(LUMBRIDGE, queue);
		for (Transport teleport : transports.getOrDefault(Transport.UNDEFINED_ORIGIN, Set.of()))
		{
			visit(teleport.getDestination(), queue);
		}
		while (!queue.isEmpty())
		{
			int tile = queue.pop();
			for (int neighbour : map.ordinaryWalkingNeighbors(tile))
			{
				visit(neighbour, queue);
			}
			for (Transport transport : transports.getOrDefault(tile, Set.of()))
			{
				visit(transport.getDestination(), queue);
			}
		}
	}

	private void visit(int packed, IntQueue queue)
	{
		BitSet bits = reached[WorldPointUtil.unpackWorldPlane(packed)];
		int index = (WorldPointUtil.unpackWorldY(packed) << 15) | WorldPointUtil.unpackWorldX(packed);
		if (!bits.get(index))
		{
			bits.set(index);
			queue.push(packed);
		}
	}

	Status classify(Location location)
	{
		if (isReached(location.x, location.y, location.plane))
		{
			return Status.REACHABLE;
		}
		if (map.isBlocked(location.x, location.y, location.plane))
		{
			// Shortest Path walks to a nearby open tile when the target is blocked.
			for (int dx = -1; dx <= 1; dx++)
			{
				for (int dy = -1; dy <= 1; dy++)
				{
					if (isReached(location.x + dx, location.y + dy, location.plane))
					{
						return Status.BLOCKED;
					}
				}
			}
		}
		return Status.UNREACHABLE;
	}

	private boolean isReached(int x, int y, int plane)
	{
		return x >= 0 && y >= 0 && reached[plane].get((y << 15) | x);
	}

	static List<Location> readLocations(Path path) throws IOException
	{
		List<Location> locations = new ArrayList<>();
		List<String> lines = Files.readAllLines(path, StandardCharsets.UTF_8);
		for (int i = 0; i < lines.size(); i++)
		{
			String line = lines.get(i);
			int comment = line.indexOf('#');
			if (comment >= 0)
			{
				line = line.substring(0, comment);
			}
			if (line.isBlank())
			{
				continue;
			}
			int tab = line.indexOf('\t');
			String coordinates = tab >= 0 ? line.substring(0, tab) : line;
			String label = tab >= 0 ? line.substring(tab + 1).trim() : "";
			String[] parts = coordinates.trim().split("\\s+");
			try
			{
				if (parts.length != 3)
				{
					throw new NumberFormatException();
				}
				int x = Integer.parseInt(parts[0]);
				int y = Integer.parseInt(parts[1]);
				int plane = Integer.parseInt(parts[2]);
				if (x < 0 || x > 0x7FFF || y < 0 || y > 0x7FFF || plane < 0 || plane > 3)
				{
					throw new NumberFormatException();
				}
				locations.add(new Location(i + 1, x, y, plane, label));
			}
			catch (NumberFormatException e)
			{
				throw new IllegalArgumentException(path + ":" + (i + 1)
					+ ": expected 'x y plane', optionally followed by a tab and a label, but got: " + lines.get(i));
			}
		}
		return locations;
	}

	static String report(List<Location> locations, String ref, String failOn, long blocked, long unreachable)
	{
		StringBuilder out = new StringBuilder();
		out.append("## Location check\n\n");
		out.append("Checked ").append(locations.size()).append(" locations against Shortest Path `")
			.append(ref).append("`, with everything unlocked.\n\n");
		out.append("- Reachable: ").append(locations.size() - blocked - unreachable).append('\n');
		out.append("- Blocked, next to a reachable tile: ").append(blocked)
			.append(failOn.equals("blocked") ? " (fails the check)" : " (allowed)").append('\n');
		out.append("- Unreachable: ").append(unreachable).append("\n\n");
		// List only the tiles that fail the check; allowed blocked tiles are in the results file
		boolean listBlocked = failOn.equals("blocked");
		if (unreachable > 0 || (listBlocked && blocked > 0))
		{
			out.append("| Status | Tile | Label | Line |\n");
			out.append("| --- | --- | --- | --- |\n");
			for (Location location : locations)
			{
				if (location.status == Status.UNREACHABLE || (listBlocked && location.status == Status.BLOCKED))
				{
					out.append("| ").append(location.status.name().toLowerCase())
						.append(" | `").append(location.tile())
						.append("` | ").append(location.label.replace("|", "\\|"))
						.append(" | ").append(location.line).append(" |\n");
				}
			}
		}
		return out.toString();
	}

	static String results(List<Location> locations)
	{
		StringBuilder out = new StringBuilder();
		for (Location location : locations)
		{
			out.append(location.status.name().toLowerCase()).append('\t')
				.append(location.tile()).append('\t').append(location.label).append('\n');
		}
		return out.toString();
	}

	private static Map<String, String> parseArgs(String[] args)
	{
		Map<String, String> options = new HashMap<>();
		for (int i = 0; i < args.length; i += 2)
		{
			if (!args[i].startsWith("--") || i + 1 >= args.length)
			{
				throw new IllegalArgumentException("Usage: --locations FILE [--report FILE] [--results FILE]"
					+ " [--fail-on unreachable|blocked] [--ref NAME]");
			}
			options.put(args[i].substring(2), args[i + 1]);
		}
		return options;
	}

	private static String required(Map<String, String> options, String name)
	{
		String value = options.get(name);
		if (value == null)
		{
			throw new IllegalArgumentException("Missing --" + name);
		}
		return value;
	}
	/** A first-in, first-out queue of ints, to avoid boxing millions of tiles. */
	private static final class IntQueue
	{
		private int[] items = new int[1 << 16];
		private int head;
		private int tail;

		boolean isEmpty()
		{
			return head == tail;
		}

		int pop()
		{
			return items[head++];
		}

		void push(int value)
		{
			if (tail == items.length)
			{
				int size = tail - head;
				int[] next = size > items.length / 2 ? new int[items.length * 2] : items;
				System.arraycopy(items, head, next, 0, size);
				items = next;
				head = 0;
				tail = size;
			}
			items[tail++] = value;
		}
	}
}
