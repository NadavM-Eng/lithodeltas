package net.lithodeltas.delta;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Plans the channel network of one delta, outlets first.
 *
 * Planning happens in a "local" frame where the fan points straight out to sea (+z).
 * At the end the whole network is turned by the fan angle, so rivers can arrive at an angle.
 *
 * Flow:
 *     1. Choose 3–5 outlet points around the lobe (LobeShape). Outer outlets sit on
 *        the lobe's sides and face sideways, not only seaward. Spacing is fixed first, so the
 *        outlet count is guaranteed, not hoped for.
 *     2. Draw the main shaft: river (arriving at its own angle) -> apex (first split, inland)
 *        -> main outlet.
 *     3. Outlets left of the main outlet form the left group, right ones the right group.
 *        One group forks off exactly at the apex; the other forks a bit later.
 *     4. Each group is served by one branch heading to its middle outlet. The group's other
 *        outlets fork off that branch (recursively), so branches split by angle order and
 *        do not cross each other by construction.
 *     5. Widths: a child starts narrower than its parent, and the parent gets narrower right
 *        after every fork (flow is shared), then keeps tapering toward the sea.
 *     6. Channels that come too close are gently pushed apart (NetworkRelaxer).
 *     7. Merges: some channels send a link into a neighbouring channel downstream. The source
 *        narrows after the split; the receiver widens a little after the join, then tapers again.
 *     8. Small dead-end marsh creeks on the outer islands.
 *     9. Turn everything by the fan angle (world frame).
 */
public final class NetworkPlanner {

    /** A planned outlet: arc position along the lobe edge, point, and leaving direction. */
    private record Outlet(
            double arc,
            Vec2 point,
            Vec2 direction
    ) {
    }

    private final DeltaSettings settings;
    private final DeltaShape shape;
    private final Rng rng;
    private final CurveBuilder curves;
    private final ValueNoise frontNoise;
    private final ChannelNetwork network;

    private final LobeShape lobe;

    private double[] arcAngles;
    private double[] arcLengths;

    /**
     * Create a planner for one delta.
     *
     * Args:
     *     settings
     *         Generator settings.
     *     shape
     *         This delta's random choices.
     *     seed
     *         Seed used for all planning randomness (already includes the attempt number).
     *
     * Returns:
     *     A new planner.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     IllegalArgumentException
     *         When a setting is missing.
     */
    public NetworkPlanner(
            DeltaSettings settings,
            DeltaShape shape,
            long seed
    ) {
        this.settings = settings;
        this.shape = shape;
        this.rng = Rng.derive(seed, 0x504C414EL);
        this.curves = new CurveBuilder(settings, shape.curviness());
        this.frontNoise = new ValueNoise(seed ^ 0x46524F4EL);

        this.lobe = new LobeShape(settings, shape.frontWidth() / 2.0, shape.reach());

        Vec2 apex = new Vec2(0, -shape.inland());
        this.network = new ChannelNetwork(shape, apex);
    }

    /**
     * Run all planning steps.
     *
     * Args:
     *     None
     *
     * Returns:
     *     The planned network, in world coordinates.
     *
     * Side effects:
     *     Advances the planner's random source.
     *
     * Raises:
     *     None
     */
    public ChannelNetwork plan() {
        buildArcTable();

        List<Outlet> outlets = planOutlets();
        Outlet mainOutlet = outlets.get(0);

        List<Outlet> left = new ArrayList<>();
        List<Outlet> right = new ArrayList<>();

        for (Outlet outlet : outlets.subList(1, outlets.size())) {
            if (outlet.arc() < mainOutlet.arc()) {
                left.add(outlet);
            } else {
                right.add(outlet);
            }
        }

        Channel main = buildMain(mainOutlet);

        boolean leftFirst = rng.nextDouble() < 0.5;
        double earlier = 1 - settings.num("fork.inland_pull") * shape.inlandComplexity();
        double secondFraction = rng.range(settings.num("fork.second_side_min"), settings.num("fork.second_side_max")) * earlier;

        double leftFraction = leftFirst ? 0.0 : secondFraction;
        double rightFraction = leftFirst ? secondFraction : 0.0;

        if (left.isEmpty() && !right.isEmpty()) {
            rightFraction = 0.0;
        }

        if (right.isEmpty() && !left.isEmpty()) {
            leftFraction = 0.0;
        }

        if (!left.isEmpty()) {
            attachGroup(main, leftFraction, left, -1, 1);
        }

        if (!right.isEmpty()) {
            attachGroup(main, rightFraction, right, 1, 1);
        }

        new NetworkRelaxer(settings, network).relax();

        if (settings.flag("rejoin.enabled")) {
            planMerges();
        }

        keepChildrenNarrower();
        planCreeks();
        turnToWorld();

        return network;
    }


    /* ------------------------------------------------------------------
       Lobe and outlets
       ------------------------------------------------------------------ */

    /**
     * Point on the lobe edge at an angle from the fan axis.
     *
     * Args:
     *     angle
     *         Radians; 0 points straight out to sea, negative is left, positive is right.
     *
     * Returns:
     *     The edge point in the local frame (before noise).
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private Vec2 lobeEdge(
            double angle
    ) {
        return lobe.edge(angle);
    }

    /**
     * Tabulate arc length along the lobe edge, limited to angles whose outlet still lies
     * offshore after the fan is turned to the world frame.
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Fills arcAngles and arcLengths (arc length is 0 at angle 0, negative to the left).
     *
     * Raises:
     *     None
     */
    private void buildArcTable() {
        double maxAngle = Math.toRadians(settings.num("outlets.side_angle_degrees"));
        double minOffshore = settings.num("outlets.min_offshore") * shape.sizeMultiplier();
        double step = Math.toRadians(0.5);

        double leftLimit = -maxAngle;
        double rightLimit = maxAngle;

        for (double angle = 0; angle >= -maxAngle; angle -= step) {
            if (lobeEdge(angle).rotate(shape.fanAngle()).z() < minOffshore) {
                leftLimit = angle + step;
                break;
            }
        }

        for (double angle = 0; angle <= maxAngle; angle += step) {
            if (lobeEdge(angle).rotate(shape.fanAngle()).z() < minOffshore) {
                rightLimit = angle - step;
                break;
            }
        }

        int count = (int) Math.round((rightLimit - leftLimit) / step) + 1;
        arcAngles = new double[count];
        arcLengths = new double[count];

        for (int index = 0; index < count; index++) {
            arcAngles[index] = leftLimit + index * step;

            if (index > 0) {
                double piece = lobeEdge(arcAngles[index]).distance(lobeEdge(arcAngles[index - 1]));
                arcLengths[index] = arcLengths[index - 1] + piece;
            }
        }

        double zeroArc = arcAt(0.0);

        for (int index = 0; index < count; index++) {
            arcLengths[index] -= zeroArc;
        }
    }

    /**
     * Arc length at an angle (linear interpolation in the table).
     *
     * Args:
     *     angle
     *         Lobe angle in radians.
     *
     * Returns:
     *     Arc length in blocks (relative to the table's current zero).
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private double arcAt(
            double angle
    ) {
        int last = arcAngles.length - 1;
        double clamped = Math.max(arcAngles[0], Math.min(arcAngles[last], angle));

        for (int index = 1; index <= last; index++) {
            if (arcAngles[index] >= clamped) {
                double span = arcAngles[index] - arcAngles[index - 1];
                double t = span > 0 ? (clamped - arcAngles[index - 1]) / span : 0;

                return arcLengths[index - 1] + (arcLengths[index] - arcLengths[index - 1]) * t;
            }
        }

        return arcLengths[last];
    }

    /**
     * Angle at an arc length (inverse of arcAt).
     *
     * Args:
     *     arc
     *         Arc length in blocks.
     *
     * Returns:
     *     Lobe angle in radians.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private double angleAt(
            double arc
    ) {
        int last = arcLengths.length - 1;
        double clamped = Math.max(arcLengths[0], Math.min(arcLengths[last], arc));

        for (int index = 1; index <= last; index++) {
            if (arcLengths[index] >= clamped) {
                double span = arcLengths[index] - arcLengths[index - 1];
                double t = span > 0 ? (clamped - arcLengths[index - 1]) / span : 0;

                return arcAngles[index - 1] + (arcAngles[index] - arcAngles[index - 1]) * t;
            }
        }

        return arcAngles[last];
    }

    /**
     * Choose outlet positions around the lobe edge.
     *
     * Args:
     *     None
     *
     * Returns:
     *     Outlets; the first one is the main outlet.
     *
     * Side effects:
     *     Advances the random source; may add a note when fewer outlets fit than planned.
     *
     * Raises:
     *     None
     */
    private List<Outlet> planOutlets() {
        double separation = settings.num("outlets.min_separation") * shape.sizeMultiplier();
        double maxAngle = Math.toRadians(settings.num("outlets.side_angle_degrees"));

        double mainAngle = shape.mainOffset() * maxAngle;
        double mainArc = arcAt(mainAngle);

        double leftEnd = arcLengths[0];
        double rightEnd = arcLengths[arcLengths.length - 1];

        int others = shape.outletCount() - 1;
        double spaceLeft = Math.max(0, mainArc - leftEnd);
        double spaceRight = Math.max(0, rightEnd - mainArc);
        int capacityLeft = (int) Math.floor(spaceLeft / separation);
        int capacityRight = (int) Math.floor(spaceRight / separation);

        double shareLeft = spaceLeft / Math.max(1e-9, spaceLeft + spaceRight);
        int countLeft = (int) Math.round(others * shareLeft + rng.range(-0.5, 0.5));
        countLeft = Math.max(0, Math.min(Math.min(others, capacityLeft), countLeft));
        int countRight = others - countLeft;

        if (countRight > capacityRight) {
            int overflow = countRight - capacityRight;
            int moved = Math.min(overflow, capacityLeft - countLeft);

            countLeft += moved;
            countRight -= moved;
        }

        if (countRight > capacityRight) {
            network.notes.add("Only " + (1 + countLeft + capacityRight) + " outlets fit around the lobe");
            countRight = capacityRight;
        }

        List<Outlet> outlets = new ArrayList<>();
        outlets.add(makeOutlet(mainArc));

        for (double arc : spreadSide(mainArc, -1, countLeft, spaceLeft, separation)) {
            outlets.add(makeOutlet(arc));
        }

        for (double arc : spreadSide(mainArc, 1, countRight, spaceRight, separation)) {
            outlets.add(makeOutlet(arc));
        }

        return outlets;
    }

    /**
     * Spread outlets on one side of the main outlet with at least the minimum separation.
     *
     * Args:
     *     mainArc
     *         Arc position of the main outlet.
     *     side
     *         -1 for left, 1 for right.
     *     count
     *         How many outlets to place.
     *     space
     *         Free arc length on this side, in blocks.
     *     separation
     *         Minimum spacing in blocks.
     *
     * Returns:
     *     Arc positions of the placed outlets.
     *
     * Side effects:
     *     Advances the random source.
     *
     * Raises:
     *     None
     */
    private List<Double> spreadSide(
            double mainArc,
            int side,
            int count,
            double space,
            double separation
    ) {
        List<Double> positions = new ArrayList<>();

        if (count == 0) {
            return positions;
        }

        double free = Math.max(0, space - count * separation);
        double[] weights = new double[count + 1];
        double weightSum = 0;

        for (int gap = 0; gap <= count; gap++) {
            weights[gap] = rng.range(0.4, 1.0);

            if (gap == count) {
                weights[gap] *= settings.num("outlets.edge_margin_weight");
            }

            weightSum += weights[gap];
        }

        double position = mainArc;

        for (int index = 0; index < count; index++) {
            double extra = free * weights[index] / weightSum;

            position += side * (separation + extra);
            positions.add(position);
        }

        return positions;
    }

    /**
     * Build an outlet at an arc position on the lobe edge.
     *
     * Args:
     *     arc
     *         Arc position in blocks.
     *
     * Returns:
     *     The outlet with its point and its outward (sideways on the flanks) direction.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private Outlet makeOutlet(
            double arc
    ) {
        double angle = angleAt(arc);
        Vec2 edge = lobeEdge(angle);

        double noiseStrength = settings.num("delta.front_noise");
        double noiseScale = settings.num("delta.front_noise_scale");
        double wobble = 1 + frontNoise.fbm1(arc, noiseScale, 2) * noiseStrength;
        Vec2 point = edge.scale(wobble);

        Vec2 outward = lobe.outward(edge);

        double maxTurn = Math.toRadians(settings.num("outlets.max_angle_degrees"));
        double turn = Math.atan2(outward.x(), outward.z());
        turn = Math.max(-maxTurn, Math.min(maxTurn, turn));

        Vec2 direction = new Vec2(0, 1).rotate(turn);

        return new Outlet(arc, point, direction);
    }


    /* ------------------------------------------------------------------
       Main shaft and branches
       ------------------------------------------------------------------ */

    /**
     * Build the main channel: upstream river, apex, main shaft and main mouth.
     *
     * The river arrives along its own angle (shape.riverAngle) and the shaft bends from
     * there toward the main outlet.
     *
     * Args:
     *     outlet
     *         The main outlet.
     *
     * Returns:
     *     The main channel (also added to the network).
     *
     * Side effects:
     *     Adds the channel to the network; advances the random source.
     *
     * Raises:
     *     None
     */
    private Channel buildMain(
            Outlet outlet
    ) {
        Channel main = new Channel(network.channels.size(), Channel.Kind.MAIN, -1, -1, 0);
        network.channels.add(main);

        double lead = settings.num("delta.upstream_lead") * shape.sizeMultiplier();
        Vec2 riverDirection = new Vec2(0, 1).rotate(shape.riverAngle() - shape.fanAngle());

        double wander = rng.range(-1, 1) * settings.num("delta.upstream_wander") * lead;
        Vec2 sideways = riverDirection.perpendicular().scale(wander);
        Vec2 upstream = network.apex.sub(riverDirection.scale(lead)).add(sideways);

        List<Vec2> river = curves.build(upstream, riverDirection, network.apex, riverDirection, rng);
        List<Vec2> shaft = curves.build(network.apex, riverDirection, outlet.point(), outlet.direction(), rng);

        main.points.addAll(river);
        main.deltaStartIndex = main.points.size() - 1;
        main.points.addAll(shaft.subList(1, shaft.size()));

        int mouth = addMouth(main, outlet.direction());

        main.outlet = true;
        main.mouthPoints = mouth;

        int count = main.size();
        main.width = new double[count];
        main.depth = new double[count];

        int deltaPoints = count - main.deltaStartIndex - 1;

        for (int index = 0; index < count; index++) {
            double fraction = 0;

            if (index > main.deltaStartIndex) {
                fraction = Math.min(1.0, (index - main.deltaStartIndex) / (double) Math.max(1, deltaPoints - mouth));
            }

            main.width[index] = lerp(shape.mainWidthStart(), shape.mainWidthEnd(), fraction);
            main.depth[index] = lerp(shape.mainDepthStart(), shape.mainDepthEnd(), fraction);
        }

        return main;
    }

    /**
     * Attach a branch that serves a group of outlets, then recurse for the rest of the group.
     *
     * Args:
     *     parent
     *         Channel to fork from.
     *     fraction
     *         Fork position along the parent's delta stretch (0 = its start / the apex).
     *     group
     *         Outlets this branch must serve, all on one side of the parent.
     *     side
     *         -1 when the group lies left of the parent, 1 when right.
     *     generation
     *         Generation of the new branch.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Adds channels and forks to the network; narrows the parent after the fork;
     *     advances the random source.
     *
     * Raises:
     *     None
     */
    private void attachGroup(
            Channel parent,
            double fraction,
            List<Outlet> group,
            int side,
            int generation
    ) {
        List<Outlet> sorted = new ArrayList<>(group);
        sorted.sort(Comparator.comparingDouble(Outlet::arc));

        int fromIndex = parent.kind == Channel.Kind.MAIN ? parent.deltaStartIndex : 0;
        int forkIndex = parent.indexAt(fraction, fromIndex);
        int lastUsable = parent.size() - 1 - parent.mouthPoints - 20;
        forkIndex = Math.max(fromIndex, Math.min(forkIndex, Math.max(fromIndex, lastUsable)));

        Vec2 forkPoint = parent.points.get(forkIndex);
        Vec2 parentDirection = parent.tangent(forkIndex);

        int primaryIndex = sorted.size() / 2;

        if (sorted.size() % 2 == 0 && rng.nextDouble() < 0.5) {
            primaryIndex -= 1;
        }

        Outlet primary = sorted.get(primaryIndex);

        double departureMin = settings.num("fork.departure_min_degrees");
        double departureMax = settings.num("fork.departure_max_degrees");
        double departure = Math.toRadians(rng.range(departureMin, departureMax)) * side;
        Vec2 startDirection = parentDirection.rotate(departure);

        Channel child = new Channel(network.channels.size(), Channel.Kind.BRANCH, parent.id, forkIndex, generation);
        network.channels.add(child);

        List<Vec2> path = curves.build(forkPoint, startDirection, primary.point(), primary.direction(), rng);
        child.points.addAll(path);

        child.mouthPoints = addMouth(child, primary.direction());
        child.outlet = true;

        applyBranchProfile(child, parent, forkIndex, group.size());
        narrowAfterSplit(parent, forkIndex, child.width[0]);

        network.forks.add(new ChannelNetwork.Fork(forkPoint, parent.id, child.id, forkIndex));

        List<Outlet> inner = new ArrayList<>();
        List<Outlet> outer = new ArrayList<>();

        for (Outlet outlet : sorted) {
            if (outlet == primary) {
                continue;
            }

            boolean towardParent = side < 0 ? outlet.arc() > primary.arc() : outlet.arc() < primary.arc();

            if (towardParent) {
                inner.add(outlet);
            } else {
                outer.add(outlet);
            }
        }

        double subMin = settings.num("fork.sub_min");
        double subMax = settings.num("fork.sub_max");
        double earlier = 1 - settings.num("fork.inland_pull") * shape.inlandComplexity();
        double innerFraction = rng.range(subMin, subMax) * earlier;
        double outerFraction = rng.range(subMin, subMax) * earlier;

        double spacing = settings.num("fork.min_spacing") / Math.max(1, child.size() - child.mouthPoints);

        if (!inner.isEmpty() && !outer.isEmpty() && Math.abs(innerFraction - outerFraction) < spacing) {
            outerFraction = Math.min(subMax + spacing, innerFraction + spacing);
        }

        if (!inner.isEmpty()) {
            attachGroup(child, innerFraction, inner, -side, generation + 1);
        }

        if (!outer.isEmpty()) {
            attachGroup(child, outerFraction, outer, side, generation + 1);
        }
    }

    /**
     * Give a branch a width and depth profile that narrows toward the sea.
     *
     * Args:
     *     child
     *         The branch to fill.
     *     parent
     *         The channel it forks from.
     *     forkIndex
     *         Fork point index on the parent.
     *     served
     *         Number of outlets this branch (and its own sub-branches) serve.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Sets child.width and child.depth.
     *
     * Raises:
     *     None
     */
    private void applyBranchProfile(
            Channel child,
            Channel parent,
            int forkIndex,
            int served
    ) {
        double shrink = Math.pow(settings.num("channel.generation_shrink"), child.generation - 1);
        double childRatio = settings.num("channel.child_width_ratio");

        double parentWidth = parent.width[forkIndex];
        double parentDepth = parent.depth[forkIndex];

        double servedBoost = 1 + settings.num("channel.served_width_bonus") * (served - 1);
        double startWidth = Math.min(shape.branchWidthStart() * shrink * servedBoost, parentWidth * childRatio);
        double endWidth = Math.min(shape.branchWidthEnd(), startWidth * 0.8);

        double startDepth = Math.min(shape.branchDepthStart() * shrink, parentDepth);
        double endDepth = Math.min(shape.branchDepthEnd(), startDepth);

        int count = child.size();
        int taperPoints = Math.max(1, count - child.mouthPoints - 1);

        child.width = new double[count];
        child.depth = new double[count];

        for (int index = 0; index < count; index++) {
            double fraction = Math.min(1.0, index / (double) taperPoints);

            child.width[index] = lerp(startWidth, endWidth, fraction);
            child.depth[index] = lerp(startDepth, endDepth, fraction);
        }
    }

    /**
     * Narrow a channel after water splits off it (flow is shared between both channels).
     *
     * New width = (w^p - c^p)^(1/p), where c is the width leaving and p is
     * channel.split_exponent (2 means width grows with the square root of flow).
     * The change blends in over channel.split_blend blocks after the fork.
     *
     * Args:
     *     channel
     *         The channel that loses water.
     *     forkIndex
     *         Point index of the split.
     *     leavingWidth
     *         Start width of the channel that leaves.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Lowers channel.width and channel.depth after the split.
     *
     * Raises:
     *     None
     */
    private void narrowAfterSplit(
            Channel channel,
            int forkIndex,
            double leavingWidth
    ) {
        double exponent = settings.num("channel.split_exponent");
        double blend = settings.num("channel.split_blend");
        double keepShare = settings.num("channel.split_min_keep");
        double depthFollow = settings.num("channel.split_depth_follow");

        for (int index = forkIndex; index < channel.size(); index++) {
            double width = channel.width[index];
            double remaining = Math.pow(width, exponent) - Math.pow(leavingWidth, exponent);
            double target = remaining > 0 ? Math.pow(remaining, 1.0 / exponent) : 0;

            double floor = Math.min(width, Math.max(shape.branchWidthEnd(), width * keepShare));
            target = Math.max(floor, target);

            double weight = CurveBuilder.smoothstep(0, blend, index - forkIndex);
            double newWidth = lerp(width, target, weight);

            double depthRatio = Math.pow(newWidth / width, depthFollow);
            double newDepth = Math.max(Math.min(shape.branchDepthEnd(), channel.depth[index]), channel.depth[index] * depthRatio);

            channel.width[index] = newWidth;
            channel.depth[index] = newDepth;
        }
    }

    /**
     * Final width check: every branch must start narrower than its parent at the fork.
     *
     * Later splits and merges can narrow a parent close to an earlier fork. Any branch that
     * ended up as wide as its parent is scaled down (width and depth together) so it starts
     * at channel.child_width_ratio of the parent's width there.
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     May narrow some branches.
     *
     * Raises:
     *     None
     */
    private void keepChildrenNarrower() {
        double ratio = settings.num("channel.child_width_ratio");

        for (Channel channel : network.channels) {
            if (channel.kind != Channel.Kind.BRANCH) {
                continue;
            }

            Channel parent = network.channel(channel.parentId);
            double allowed = parent.width[channel.parentIndex] * ratio;

            if (channel.width[0] < allowed) {
                continue;
            }

            double factor = allowed / channel.width[0];

            for (int index = 0; index < channel.size(); index++) {
                channel.width[index] *= factor;
            }
        }
    }

    /**
     * Extend a channel straight past its outlet so it opens cleanly into the sea.
     *
     * Args:
     *     channel
     *         Channel to extend.
     *     direction
     *         Direction to extend in.
     *
     * Returns:
     *     Number of points added.
     *
     * Side effects:
     *     Appends points to the channel.
     *
     * Raises:
     *     None
     */
    private int addMouth(
            Channel channel,
            Vec2 direction
    ) {
        int extension = (int) Math.round(settings.num("outlets.mouth_extension"));
        Vec2 end = channel.end();

        for (int step = 1; step <= extension; step++) {
            channel.points.add(end.add(direction.scale(step)));
        }

        return extension;
    }


    /* ------------------------------------------------------------------
       Merges (a channel sends a link into a neighbour downstream)
       ------------------------------------------------------------------ */

    /**
     * Add merge links between channels.
     *
     * The wanted number grows with complexity. Each link is searched for several times;
     * a link that would come too close to any other channel is discarded.
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     May add REJOIN channels, narrow sources and widen receivers; adds notes.
     *
     * Raises:
     *     None
     */
    private void planMerges() {
        int maximum = settings.integer("rejoin.maximum");
        double probability = settings.num("rejoin.probability");
        int tries = settings.integer("rejoin.tries");

        double scaled = maximum * (0.35 + 0.65 * shape.complexity());
        int wanted = 0;

        for (int slot = 0; slot < Math.round(scaled); slot++) {
            if (rng.nextDouble() < probability) {
                wanted++;
            }
        }

        int added = 0;
        int discarded = 0;

        double sourceMin = settings.num("rejoin.source_min");
        double sourceMax = settings.num("rejoin.source_max");

        for (int attempt = 0; attempt < wanted * tries && added < wanted; attempt++) {
            if (tryMerge(sourceMin, sourceMax, false)) {
                added++;
            } else {
                discarded++;
            }
        }

        if (added < wanted) {
            network.notes.add("Merges: " + added + " of " + wanted + " wanted fit cleanly (" + discarded + " proposals discarded)");
        }

        int inlandWanted = (int) Math.round(settings.num("rejoin.inland_extra") * shape.inlandComplexity());
        int inlandAdded = 0;

        for (int attempt = 0; attempt < inlandWanted * tries && inlandAdded < inlandWanted; attempt++) {
            if (tryMerge(0.02, sourceMax, true)) {
                inlandAdded++;
            }
        }

        if (inlandAdded < inlandWanted) {
            network.notes.add("Inland merges: " + inlandAdded + " of " + inlandWanted + " wanted fit cleanly");
        }
    }

    /**
     * Propose one merge link and add it when it fits.
     *
     * Inland links (requireInland) must leave from a point behind the coastline, which
     * builds a braided, more complex channel system on the inland delta plain.
     *
     * Flow:
     *     1. Pick a source channel and a point on it.
     *     2. Look ahead-left or ahead-right for a point on another channel that flows the
     *        same way, within rejoin.search_min .. rejoin.search_max blocks.
     *     3. Draw a curved link, check its land gap, then narrow the source and widen the
     *        receiver.
     *
     * Args:
     *     sourceMin
     *         Earliest position along the source channel (fraction).
     *     sourceMax
     *         Latest position along the source channel (fraction).
     *     requireInland
     *         True to only accept a source point behind the coastline.
     *
     * Returns:
     *     True when a link was added.
     *
     * Side effects:
     *     On success, adds a REJOIN channel and a fork; changes source/receiver widths.
     *
     * Raises:
     *     None
     */
    private boolean tryMerge(
            double sourceMin,
            double sourceMax,
            boolean requireInland
    ) {
        List<Channel> hosts = new ArrayList<>();

        for (Channel channel : network.channels) {
            if (channel.kind == Channel.Kind.MAIN || channel.kind == Channel.Kind.BRANCH) {
                hosts.add(channel);
            }
        }

        Channel source = hosts.get(rng.rangeInt(0, hosts.size() - 1));
        int sourceStart = source.kind == Channel.Kind.MAIN ? source.deltaStartIndex : 0;
        int sourceIndex;

        if (requireInland) {
            sourceIndex = randomInlandIndex(source, sourceStart);
        } else {
            sourceIndex = source.indexAt(rng.range(sourceMin, sourceMax), sourceStart);
        }

        if (sourceIndex < 0 || sourceIndex >= source.size() - source.mouthPoints - 20) {
            return false;
        }

        Vec2 from = source.points.get(sourceIndex);
        Vec2 flow = source.tangent(sourceIndex);
        int side = rng.nextDouble() < 0.5 ? -1 : 1;

        PointIndex.Entry target = findReceiver(source, from, flow, side);

        if (target == null) {
            return false;
        }

        Channel receiver = network.channel(target.channelId());
        int receiverIndex = target.pointIndex();
        Vec2 to = target.point();

        double departure = Math.toRadians(rng.range(settings.num("rejoin.departure_min_degrees"), settings.num("rejoin.departure_max_degrees")));
        Vec2 startDirection = flow.rotate(side * departure);
        Vec2 approach = to.sub(from).normalized();
        Vec2 endDirection = receiver.tangent(receiverIndex).scale(0.6).add(approach.scale(0.4)).normalized();

        Channel link = new Channel(network.channels.size(), Channel.Kind.REJOIN, source.id, sourceIndex, source.generation + 1);
        link.points.addAll(curves.build(from, startDirection, to, endDirection, rng));
        link.receiverId = receiver.id;
        link.receiverIndex = receiverIndex;

        double linkWidth = Math.max(shape.branchWidthEnd() + 1, source.width[sourceIndex] * settings.num("rejoin.width_ratio"));
        linkWidth = Math.min(linkWidth, receiver.width[receiverIndex]);
        double linkDepth = Math.max(shape.branchDepthEnd(), Math.min(source.depth[sourceIndex], receiver.depth[receiverIndex]) * 0.8);

        int count = link.size();
        link.width = new double[count];
        link.depth = new double[count];

        for (int index = 0; index < count; index++) {
            double fraction = index / (double) Math.max(1, count - 1);

            link.width[index] = linkWidth * (1 - 0.15 * fraction);
            link.depth[index] = linkDepth;
        }

        if (!isClear(link, source.id, receiver.id, settings.num("spacing.min_land_gap"))) {
            return false;
        }

        network.channels.add(link);
        network.forks.add(new ChannelNetwork.Fork(from, source.id, link.id, sourceIndex));

        narrowAfterSplit(source, sourceIndex, linkWidth);
        widenAfterJoin(receiver, receiverIndex, link.width[count - 1]);

        return true;
    }

    /**
     * Pick a random point of a channel that lies behind the coastline.
     *
     * Args:
     *     channel
     *         The channel.
     *     from
     *         First index to consider (the apex for the main channel).
     *
     * Returns:
     *     A point index at least rejoin.inland_margin behind the coast, or -1 when none.
     *
     * Side effects:
     *     Advances the random source.
     *
     * Raises:
     *     None
     */
    private int randomInlandIndex(
            Channel channel,
            int from
    ) {
        double margin = settings.num("rejoin.inland_margin");
        List<Integer> inland = new ArrayList<>();

        for (int index = from + 10; index < channel.size(); index++) {
            if (channel.points.get(index).z() < -margin) {
                inland.add(index);
            }
        }

        if (inland.isEmpty()) {
            return -1;
        }

        return inland.get(rng.rangeInt(0, inland.size() - 1));
    }

    /**
     * Find a point on another channel ahead of a source point, on one side.
     *
     * Args:
     *     source
     *         The source channel.
     *     from
     *         The source point.
     *     flow
     *         Source flow direction at that point.
     *     side
     *         -1 to look to the left, 1 to the right.
     *
     * Returns:
     *     A random qualifying receiving point (so links vary in length), or null when none.
     *
     * Side effects:
     *     Advances the random source.
     *
     * Raises:
     *     None
     */
    private PointIndex.Entry findReceiver(
            Channel source,
            Vec2 from,
            Vec2 flow,
            int side
    ) {
        double searchMin = settings.num("rejoin.search_min") * shape.sizeMultiplier();
        double searchMax = settings.num("rejoin.search_max") * shape.sizeMultiplier();
        double cone = Math.toRadians(settings.num("rejoin.search_cone_degrees"));

        PointIndex index = new PointIndex(8);

        for (Channel channel : network.channels) {
            boolean usable = channel.kind == Channel.Kind.MAIN || channel.kind == Channel.Kind.BRANCH;

            if (usable && channel.id != source.id) {
                index.addChannel(channel);
            }
        }

        List<PointIndex.Entry> valid = new ArrayList<>();
        int startClear = settings.integer("rejoin.receiver_start_clear");

        for (PointIndex.Entry entry : index.near(from, searchMax)) {
            Channel candidate = network.channel(entry.channelId());
            Vec2 offset = entry.point().sub(from);
            double distance = offset.length();

            boolean tooClose = distance < searchMin;
            boolean inMouth = entry.pointIndex() >= candidate.size() - candidate.mouthPoints - 15;
            boolean nearStart = entry.pointIndex() < startClear;
            boolean beforeApex = candidate.kind == Channel.Kind.MAIN && entry.pointIndex() <= candidate.deltaStartIndex;

            if (tooClose || inMouth || nearStart || beforeApex) {
                continue;
            }

            Vec2 direction = offset.normalized();
            double ahead = direction.x() * flow.x() + direction.z() * flow.z();
            double cross = flow.x() * direction.z() - flow.z() * direction.x();
            boolean onSide = side > 0 ? cross < 0 : cross > 0;

            Vec2 candidateFlow = candidate.tangent(entry.pointIndex());
            double sameWay = candidateFlow.x() * flow.x() + candidateFlow.z() * flow.z();

            if (ahead < Math.cos(cone) || !onSide || sameWay < 0.3) {
                continue;
            }

            valid.add(entry);
        }

        if (valid.isEmpty()) {
            return null;
        }

        return valid.get(rng.rangeInt(0, valid.size() - 1));
    }

    /**
     * Widen a receiver after a join, then let it return to its taper.
     *
     * The peak width is (w^p + c^p)^(1/p), capped at rejoin.width_increase above w.
     *
     * Args:
     *     receiver
     *         Channel that receives the link.
     *     joinIndex
     *         Point index of the join.
     *     joiningWidth
     *         Width of the link where it joins.
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Changes receiver.width after the join.
     *
     * Raises:
     *     None
     */
    private void widenAfterJoin(
            Channel receiver,
            int joinIndex,
            double joiningWidth
    ) {
        double exponent = settings.num("channel.split_exponent");
        double maxIncrease = settings.num("rejoin.width_increase");
        double rise = settings.num("rejoin.rise_distance");
        double recovery = settings.num("rejoin.recovery_distance");

        double width = receiver.width[joinIndex];
        double combined = Math.pow(Math.pow(width, exponent) + Math.pow(joiningWidth, exponent), 1.0 / exponent);
        double increase = Math.min(maxIncrease, combined / width - 1);

        for (int index = joinIndex; index < receiver.size(); index++) {
            double distance = index - joinIndex;
            double boost;

            if (distance < rise) {
                boost = increase * distance / rise;
            } else {
                boost = increase * Math.max(0, 1 - (distance - rise) / recovery);
            }

            receiver.width[index] *= 1 + boost;
        }
    }


    /* ------------------------------------------------------------------
       Creeks
       ------------------------------------------------------------------ */

    /**
     * Add short dead-end marsh creeks on the outer islands.
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     May add CREEK channels; advances the random source.
     *
     * Raises:
     *     None
     */
    private void planCreeks() {
        int wanted = (int) Math.round(settings.num("creek.max_count") * shape.complexity() * settings.num("marsh.amount") * 2);
        int tries = wanted * 8;
        int added = 0;

        List<Channel> hosts = new ArrayList<>();

        for (Channel channel : network.channels) {
            if (channel.kind == Channel.Kind.MAIN || channel.kind == Channel.Kind.BRANCH) {
                hosts.add(channel);
            }
        }

        for (int attempt = 0; attempt < tries && added < wanted; attempt++) {
            Channel host = hosts.get(rng.rangeInt(0, hosts.size() - 1));

            if (tryCreek(host)) {
                added++;
            }
        }
    }

    /**
     * Try to grow one creek from a host channel.
     *
     * Args:
     *     host
     *         Channel the creek branches from.
     *
     * Returns:
     *     True when the creek was accepted and added.
     *
     * Side effects:
     *     On success, adds a CREEK channel and a fork.
     *
     * Raises:
     *     None
     */
    private boolean tryCreek(
            Channel host
    ) {
        int from = host.kind == Channel.Kind.MAIN ? host.deltaStartIndex : 0;
        int index = host.indexAt(rng.range(0.25, 0.9), from);

        if (index >= host.size() - host.mouthPoints - 4) {
            return false;
        }

        Vec2 start = host.points.get(index);
        double seaward = (start.z() + shape.inland()) / shape.total();

        if (seaward < settings.num("creek.min_seaward")) {
            return false;
        }

        int side = rng.nextDouble() < 0.5 ? -1 : 1;
        double angle = Math.toRadians(rng.range(55, 85)) * side;
        Vec2 direction = host.tangent(index).rotate(angle);

        double length = rng.range(settings.num("creek.length_min"), settings.num("creek.length_max")) * shape.sizeMultiplier();
        Vec2 end = start.add(direction.rotate(rng.range(-0.4, 0.4)).scale(length));
        Vec2 endDirection = end.sub(start).normalized().rotate(rng.range(-0.6, 0.6));

        Channel creek = new Channel(network.channels.size(), Channel.Kind.CREEK, host.id, index, host.generation + 1);
        creek.points.addAll(curves.build(start, direction, end, endDirection, rng));

        int count = creek.size();
        creek.width = new double[count];
        creek.depth = new double[count];

        double widthStart = settings.num("creek.width_start");
        double widthEnd = settings.num("creek.width_end");
        double depth = settings.num("creek.depth");

        for (int point = 0; point < count; point++) {
            double fraction = point / (double) Math.max(1, count - 1);

            creek.width[point] = lerp(widthStart, widthEnd, fraction);
            creek.depth[point] = depth;
        }

        if (!isClear(creek, host.id, -1, settings.num("creek.clearance"))) {
            return false;
        }

        if (!staysInsideLobe(creek)) {
            return false;
        }

        network.channels.add(creek);
        network.forks.add(new ChannelNetwork.Fork(start, host.id, creek.id, index));

        return true;
    }

    /**
     * Check that a creek stays on delta land, inside the lobe.
     *
     * Args:
     *     creek
     *         The proposed creek (local frame).
     *
     * Returns:
     *     True when every point is at least creek.front_margin blocks inside the lobe edge.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private boolean staysInsideLobe(
            Channel creek
    ) {
        double margin = settings.num("creek.front_margin");

        for (Vec2 point : creek.points) {
            if (point.z() < 0) {
                continue;
            }

            if (lobe.distanceInside(point) < margin) {
                return false;
            }
        }

        return true;
    }


    /* ------------------------------------------------------------------
       Shared helpers
       ------------------------------------------------------------------ */

    /**
     * Check that a new channel keeps a land gap from every other channel.
     *
     * Points near its own start (and near its end, for a merge link) may touch the channels
     * it connects to. For merge links this junction zone matches the validator's
     * (spacing.junction_radius + main width); for creeks it is small.
     *
     * Args:
     *     candidate
     *         The proposed channel (not yet in the network).
     *     connectedA
     *         Id of a channel it is allowed to touch at its start.
     *     connectedB
     *         Id of a channel it is allowed to touch at its end, or -1.
     *     gap
     *         Minimum land gap in blocks.
     *
     * Returns:
     *     True when the candidate fits.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private boolean isClear(
            Channel candidate,
            int connectedA,
            int connectedB,
            double gap
    ) {
        PointIndex index = new PointIndex(8);

        for (Channel channel : network.channels) {
            index.addChannel(channel);
        }

        double maxHalfWidth = shape.mainWidthStart() / 2.0;
        double junctionReach = connectedB >= 0
                ? settings.num("spacing.junction_radius") + shape.mainWidthStart()
                : maxHalfWidth + gap * 2;
        int count = candidate.size();

        for (int point = 0; point < count; point++) {
            Vec2 position = candidate.points.get(point);
            double halfWidth = candidate.width[point] / 2.0;
            double radius = halfWidth + maxHalfWidth + gap;

            boolean nearStart = position.distance(candidate.start()) < junctionReach;
            boolean nearEnd = position.distance(candidate.end()) < junctionReach;

            for (PointIndex.Entry entry : index.near(position, radius)) {
                boolean allowedStart = entry.channelId() == connectedA && nearStart;
                boolean allowedEnd = entry.channelId() == connectedB && nearEnd;

                if (allowedStart || allowedEnd) {
                    continue;
                }

                double clearance = entry.point().distance(position) - entry.halfWidth() - halfWidth;

                if (clearance < gap) {
                    return false;
                }
            }
        }

        return true;
    }

    /**
     * Turn the finished network from the local frame into the world frame.
     *
     * Args:
     *     None
     *
     * Returns:
     *     None
     *
     * Side effects:
     *     Rotates every channel point, fork and the apex around the coast origin.
     *
     * Raises:
     *     None
     */
    private void turnToWorld() {
        double angle = shape.fanAngle();

        for (Channel channel : network.channels) {
            for (int index = 0; index < channel.size(); index++) {
                channel.points.set(index, channel.points.get(index).rotate(angle));
            }
        }

        for (int index = 0; index < network.forks.size(); index++) {
            ChannelNetwork.Fork fork = network.forks.get(index);
            Vec2 turned = fork.point().rotate(angle);

            network.forks.set(index, new ChannelNetwork.Fork(turned, fork.parentId(), fork.childId(), fork.parentIndex()));
        }

        network.apex = network.apex.rotate(angle);
    }

    /**
     * Linear interpolation.
     *
     * Args:
     *     from
     *         Value at fraction 0.
     *     to
     *         Value at fraction 1.
     *     fraction
     *         Position between them.
     *
     * Returns:
     *     The interpolated value.
     *
     * Side effects:
     *     None
     *
     * Raises:
     *     None
     */
    private static double lerp(
            double from,
            double to,
            double fraction
    ) {
        return from + (to - from) * fraction;
    }
}
