package tau.peers;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** A group of Tau nodes that can be shown or hidden together, independent of the entities themselves. */
public final class PeerLayer implements PeerSource {

	/** Key prefix lets hidden layers keep their layout without reading their records. */
	public record Group(String preference, String label, String keyPrefix, int limit) {}

	public static final Group EXAMPLES = new Group("peers.examples", "Show examples", "did:example:", Integer.MAX_VALUE);
	// Each service is a root. Bound pairwise layout work as for P2P peers.
	public static final Group SERVICES = new Group("peers.services", "Show services", "local:", 64);

	private final Group group;
	private final PeerSource source;
	private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
	private volatile boolean shown;

	public PeerLayer(Group group, PeerSource source, boolean shown) {
		this.group = group;
		this.source = source;
		this.shown = shown;
	}

	public Group group() {
		return group;
	}

	/** Keep a placement when this layer is hidden or the entry is beyond the drawing limit. */
	boolean retainsPlacement(String key) {
		return key.startsWith(group.keyPrefix()) && (!shown || source.graph().get(key) != null);
	}

	public int total() {
		return shown ? source.graph().size() : 0;
	}

	@Override
	public List<PeerLayer> layers() {
		return List.of(this);
	}

	public boolean shown() {
		return shown;
	}

	/** Shows or hides the group, telling whoever follows this source. */
	public void setShown(boolean shown) {
		if (this.shown == shown) return;
		if (shown) source.refresh();
		this.shown = shown;
		for (Runnable r : listeners) r.run();
	}

	@Override
	public PeerGraph graph() {
		if (!shown) return PeerGraph.EMPTY;
		PeerGraph graph = source.graph();
		if (graph.size() <= group.limit()) return graph;
		return new PeerGraph(graph.nodes().subList(0, group.limit()));
	}

	@Override
	public boolean sample() {
		return shown && source.sample();
	}

	@Override
	public void refresh() {
		if (shown) source.refresh();
	}

	@Override
	public AutoCloseable onChange(Runnable changed) {
		listeners.add(changed);
		AutoCloseable inner = source.onChange(() -> {
			if (shown) changed.run();
		});
		return () -> {
			listeners.remove(changed);
			inner.close();
		};
	}
}
