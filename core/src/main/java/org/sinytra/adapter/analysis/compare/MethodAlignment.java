package org.sinytra.adapter.analysis.compare;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntFunction;

import org.jetbrains.annotations.Nullable;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.IincInsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.LineNumberNode;
import org.objectweb.asm.tree.LookupSwitchInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.MultiANewArrayInsnNode;
import org.objectweb.asm.tree.TableSwitchInsnNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.objectweb.asm.tree.analysis.SourceValue;

import org.sinytra.adapter.analysis.flow.DataFlow;
import org.sinytra.adapter.util.OpcodeUtil;

public final class MethodAlignment {
    private static final int MAX_LCS_CELLS = 250000;

    public enum Confidence {
        EXACT, FINGERPRINT, POSITIONAL
    }

    public record Match(AbstractInsnNode dirty, Confidence confidence) {
    }

    public record Hunk(List<AbstractInsnNode> dirtyInsns, @Nullable AbstractInsnNode cleanBefore,
            @Nullable AbstractInsnNode cleanAfter) {
    }

    private record Fingerprint(String insn, List<String> producers) {
    }

    private record Pairing(int dirty, Confidence confidence, boolean inOrder) {
    }

    private final List<AbstractInsnNode> clean;
    private final List<AbstractInsnNode> dirty;
    private final DataFlow dirtyFlow;
    private final Map<AbstractInsnNode, Integer> cleanIndices = new HashMap<>();
    private final Fingerprint[] cleanPrints;
    private final Fingerprint[] dirtyPrints;
    private final Map<Integer, Pairing> pairings = new HashMap<>();
    private final Map<Integer, Integer> reverse = new HashMap<>();

    private MethodAlignment(DataFlow cleanFlow, DataFlow dirtyFlow, boolean preserveLocalSlots) {
        this.clean = realInsns(cleanFlow.method());
        this.dirty = realInsns(dirtyFlow.method());
        this.dirtyFlow = dirtyFlow;
        for (int i = 0; i < this.clean.size(); i++) {
            this.cleanIndices.put(this.clean.get(i), i);
        }
        this.cleanPrints = fingerprints(cleanFlow, this.clean, preserveLocalSlots);
        this.dirtyPrints = fingerprints(dirtyFlow, this.dirty, preserveLocalSlots);
        alignInOrder();
        alignMoved();
    }

    public static MethodAlignment align(MethodNode cleanMethod, MethodNode dirtyMethod) {
        return new MethodAlignment(DataFlow.of(cleanMethod), DataFlow.of(dirtyMethod), false);
    }

    // Unlike local relocation, a constant rewrite must not pair a store with a different slot.
    public static MethodAlignment alignConsumers(DataFlow cleanFlow, DataFlow dirtyFlow) {
        return new MethodAlignment(cleanFlow, dirtyFlow, true);
    }

    public double similarity() {
        int total = this.clean.size() + this.dirty.size();
        return total == 0 ? 1 : 2.0 * this.pairings.size() / total;
    }

    public double dirtyCoverage() {
        return this.dirty.isEmpty() ? 0 : (double) this.pairings.size() / this.dirty.size();
    }

    public List<Match> find(AbstractInsnNode cleanInsn) {
        Integer index = indexOf(cleanInsn);
        if (index == null) {
            return List.of();
        }
        Pairing pairing = this.pairings.get(index);
        if (pairing != null) {
            return List.of(new Match(this.dirty.get(pairing.dirty()), pairing.confidence()));
        }

        int[] range = dirtyRangeAround(index);
        List<Match> matches = new ArrayList<>();
        for (int i = range[0]; i < range[1]; i++) {
            if (!this.reverse.containsKey(i) && this.dirtyPrints[i].insn().equals(this.cleanPrints[index].insn())) {
                matches.add(new Match(this.dirty.get(i), Confidence.POSITIONAL));
            }
        }
        return matches;
    }

    public List<AbstractInsnNode> findDirtyAround(AbstractInsnNode cleanInsn) {
        Integer index = indexOf(cleanInsn);
        if (index == null || this.pairings.containsKey(index)) {
            return List.of();
        }
        int[] range = dirtyRangeAround(index);
        List<AbstractInsnNode> insns = new ArrayList<>();
        for (int i = range[0]; i < range[1]; i++) {
            if (!this.reverse.containsKey(i)) {
                insns.add(this.dirty.get(i));
            }
        }
        return insns;
    }

    private int[] dirtyRangeAround(int index) {
        int from = 0;
        for (int i = index - 1; i >= 0; i--) {
            if (isAnchor(i)) {
                from = this.pairings.get(i).dirty() + 1;
                break;
            }
        }
        int to = this.dirty.size();
        for (int i = index + 1; i < this.clean.size(); i++) {
            if (isAnchor(i)) {
                to = this.pairings.get(i).dirty();
                break;
            }
        }
        return new int[]{from, to};
    }

    private boolean isAnchor(int cleanIndex) {
        Pairing pairing = this.pairings.get(cleanIndex);
        return pairing != null && pairing.inOrder() && !OpcodeUtil.isLoadOpcode(this.clean.get(cleanIndex).getOpcode());
    }

    @Nullable
    public AbstractInsnNode resolve(AbstractInsnNode cleanInsn) {
        List<Match> matches = find(cleanInsn);
        return matches.size() == 1 && matches.getFirst().confidence() != Confidence.POSITIONAL
                ? matches.getFirst().dirty()
                : null;
    }

    public boolean isInOrderMatch(AbstractInsnNode cleanInsn, AbstractInsnNode dirtyInsn) {
        Pairing match = this.pairings.get(this.cleanIndices.get(cleanInsn));
        return match != null && match.inOrder() && this.dirty.get(match.dirty()) == dirtyInsn
                && InsnComparator.insnEqual(cleanInsn, dirtyInsn);
    }

    /// Resolve a changed operand's consumer only when its identity survives independently of diff tie-breaking.
    @Nullable
    public AbstractInsnNode resolveUniqueConsumer(AbstractInsnNode consumer) {
        Integer index = this.cleanIndices.get(consumer);
        Pairing match = this.pairings.get(index);
        if (match == null || !match.inOrder()) {
            return null;
        }
        AbstractInsnNode candidate = this.dirty.get(match.dirty());
        if (!InsnComparator.insnEqual(consumer, candidate)) {
            return null;
        }
        if (consumer instanceof JumpInsnNode jump && candidate instanceof JumpInsnNode changed
                && (!sameSuccessor(jump.label, changed.label)
                        || !sameFallthrough(jump.getNext(), changed.getNext(), match.dirty() + 1))) {
            return null;
        }
        if (consumer instanceof TableSwitchInsnNode select && candidate instanceof TableSwitchInsnNode changed
                && !sameSwitchTargets(select.dflt, select.labels, changed.dflt, changed.labels)) {
            return null;
        }
        if (consumer instanceof LookupSwitchInsnNode select && candidate instanceof LookupSwitchInsnNode changed
                && !sameSwitchTargets(select.dflt, select.labels, changed.dflt, changed.labels)) {
            return null;
        }
        for (int direction = -1; direction <= 1; direction += 2) {
            int limit = direction < 0 ? -1 : this.dirty.size();
            for (int i = index + direction; i >= 0 && i < this.clean.size(); i += direction) {
                // An unchanged call with distinct operands can separate two same-signature calls.
                Pairing anchor = this.pairings.get(i);
                if (anchor != null && anchor.inOrder() && anchor.confidence() == Confidence.EXACT
                        && (this.clean.get(i) instanceof MethodInsnNode || this.clean.get(i) instanceof FieldInsnNode)
                        && !this.cleanPrints[i].producers().contains("*")
                        && unique(this.cleanPrints, i) && unique(this.dirtyPrints, anchor.dirty())) {
                    limit = anchor.dirty();
                    break;
                }
                if (InsnComparator.insnEqual(consumer, this.clean.get(i))) {
                    return null;
                }
            }
            for (int i = match.dirty() + direction; i != limit; i += direction) {
                if (InsnComparator.insnEqual(consumer, this.dirty.get(i))) {
                    return null;
                }
            }
        }
        return candidate;
    }

    private boolean sameSuccessor(AbstractInsnNode cleanStart, AbstractInsnNode dirtyStart) {
        for (int hops = 0;; hops++) {
            AbstractInsnNode from = firstRealInsn(cleanStart);
            AbstractInsnNode to = firstRealInsn(dirtyStart);
            if (!isInOrderMatch(from, to)) {
                return false;
            }
            // A chain this long has already revisited a matched jump, proving the same cycle.
            if (!(from instanceof JumpInsnNode jump) || jump.getOpcode() != Opcodes.GOTO
                    || hops == this.clean.size()) {
                return true;
            }
            cleanStart = jump.label;
            dirtyStart = ((JumpInsnNode) to).label;
        }
    }

    private boolean sameFallthrough(AbstractInsnNode cleanStart, AbstractInsnNode dirtyStart, int dirtyIndex) {
        if (sameSuccessor(cleanStart, dirtyStart)) {
            return true;
        }

        Integer index = indexOf(cleanStart);
        Pairing match = this.pairings.get(index);
        if (match == null || !match.inOrder() || match.dirty() <= dirtyIndex) {
            return false;
        }
        // Only skip unmatched insertions before the original successor, never advance into another block.
        for (AbstractInsnNode insn = dirtyStart; insn != null; insn = insn.getNext()) {
            if (insn instanceof LabelNode label && this.dirtyFlow.isBranchTarget(label)) {
                return false;
            }
            if (!isPseudo(insn)) {
                if (dirtyIndex == match.dirty()) {
                    return sameSuccessor(this.clean.get(index), insn);
                }
                if (this.reverse.containsKey(dirtyIndex++) || DataFlow.endsBasicBlock(insn)) {
                    return false;
                }
            }
        }
        return false;
    }

    private boolean sameSwitchTargets(LabelNode cleanDefault, List<LabelNode> cleanLabels, LabelNode dirtyDefault,
            List<LabelNode> dirtyLabels) {
        if (!sameSuccessor(cleanDefault, dirtyDefault)) {
            return false;
        }
        for (int i = 0; i < cleanLabels.size(); i++) {
            if (!sameSuccessor(cleanLabels.get(i), dirtyLabels.get(i))) {
                return false;
            }
        }
        return true;
    }

    private static boolean unique(Fingerprint[] prints, int index) {
        for (int i = 0; i < prints.length; i++) {
            if (i != index && prints[index].equals(prints[i])) {
                return false;
            }
        }
        return true;
    }

    public List<Hunk> findHunks() {
        List<Hunk> hunks = new ArrayList<>();
        int start = -1;
        for (int i = 0; i <= this.dirty.size(); i++) {
            boolean unmatched = i < this.dirty.size() && !this.reverse.containsKey(i);
            if (unmatched && start == -1) {
                start = i;
            } else if (!unmatched && start != -1) {
                hunks.add(
                        new Hunk(List.copyOf(this.dirty.subList(start, i)), cleanPartner(start - 1), cleanPartner(i)));
                start = -1;
            }
        }
        return hunks;
    }

    @Nullable
    private AbstractInsnNode cleanPartner(int dirtyIndex) {
        Integer cleanIndex = dirtyIndex >= 0 && dirtyIndex < this.dirty.size() ? this.reverse.get(dirtyIndex) : null;
        return cleanIndex != null ? this.clean.get(cleanIndex) : null;
    }

    @Nullable
    private Integer indexOf(AbstractInsnNode insn) {
        return this.cleanIndices.get(firstRealInsn(insn));
    }

    @Nullable
    private static AbstractInsnNode firstRealInsn(@Nullable AbstractInsnNode insn) {
        while (insn != null && isPseudo(insn)) {
            insn = insn.getNext();
        }
        return insn;
    }

    private void alignInOrder() {
        diff(0, this.clean.size(), 0, this.dirty.size(), i -> this.cleanPrints[i], i -> this.dirtyPrints[i],
                Confidence.EXACT);

        List<Integer> matched = new ArrayList<>(this.pairings.keySet());
        Collections.sort(matched);
        int prevClean = -1;
        int prevDirty = -1;
        for (int cleanIndex : matched) {
            int dirtyIndex = this.pairings.get(cleanIndex).dirty();
            diff(prevClean + 1, cleanIndex, prevDirty + 1, dirtyIndex, i -> this.cleanPrints[i].insn(),
                    i -> this.dirtyPrints[i].insn(), Confidence.FINGERPRINT);
            prevClean = cleanIndex;
            prevDirty = dirtyIndex;
        }
        diff(prevClean + 1, this.clean.size(), prevDirty + 1, this.dirty.size(), i -> this.cleanPrints[i].insn(),
                i -> this.dirtyPrints[i].insn(), Confidence.FINGERPRINT);
    }

    private void alignMoved() {
        Map<Fingerprint, List<Integer>> cleanUnmatched = new HashMap<>();
        for (int i = 0; i < this.clean.size(); i++) {
            if (!this.pairings.containsKey(i)) {
                cleanUnmatched.computeIfAbsent(this.cleanPrints[i], k -> new ArrayList<>()).add(i);
            }
        }
        Map<Fingerprint, List<Integer>> dirtyUnmatched = new HashMap<>();
        for (int i = 0; i < this.dirty.size(); i++) {
            if (!this.reverse.containsKey(i)) {
                dirtyUnmatched.computeIfAbsent(this.dirtyPrints[i], k -> new ArrayList<>()).add(i);
            }
        }
        cleanUnmatched.forEach((print, cleanIndices) -> {
            List<Integer> dirtyIndices = dirtyUnmatched.get(print);
            if (cleanIndices.size() == 1 && dirtyIndices != null && dirtyIndices.size() == 1) {
                pair(cleanIndices.getFirst(), dirtyIndices.getFirst(), Confidence.FINGERPRINT, false);
            }
        });
    }

    private void diff(int cleanFrom, int cleanTo, int dirtyFrom, int dirtyTo, IntFunction<Object> cleanKey,
            IntFunction<Object> dirtyKey, Confidence confidence) {
        while (cleanFrom < cleanTo && dirtyFrom < dirtyTo
                && cleanKey.apply(cleanFrom).equals(dirtyKey.apply(dirtyFrom))) {
            pair(cleanFrom++, dirtyFrom++, confidence, true);
        }
        while (cleanFrom < cleanTo && dirtyFrom < dirtyTo
                && cleanKey.apply(cleanTo - 1).equals(dirtyKey.apply(dirtyTo - 1))) {
            pair(--cleanTo, --dirtyTo, confidence, true);
        }
        if (cleanFrom >= cleanTo || dirtyFrom >= dirtyTo) {
            return;
        }

        Map<Object, int[]> counts = new HashMap<>();
        for (int i = cleanFrom; i < cleanTo; i++) {
            int[] entry = counts.computeIfAbsent(cleanKey.apply(i), k -> new int[]{0, 0, -1, -1});
            entry[0]++;
            entry[2] = i;
        }
        for (int i = dirtyFrom; i < dirtyTo; i++) {
            int[] entry = counts.get(dirtyKey.apply(i));
            if (entry != null) {
                entry[1]++;
                entry[3] = i;
            }
        }
        List<int[]> unique = new ArrayList<>();
        for (int[] entry : counts.values()) {
            if (entry[0] == 1 && entry[1] == 1) {
                unique.add(new int[]{entry[2], entry[3]});
            }
        }
        if (unique.isEmpty()) {
            lcs(cleanFrom, cleanTo, dirtyFrom, dirtyTo, cleanKey, dirtyKey, confidence);
            return;
        }
        unique.sort(Comparator.comparingInt(pair -> pair[0]));
        List<int[]> anchors = longestIncreasing(unique);

        int prevClean = cleanFrom - 1;
        int prevDirty = dirtyFrom - 1;
        for (int[] anchor : anchors) {
            diff(prevClean + 1, anchor[0], prevDirty + 1, anchor[1], cleanKey, dirtyKey, confidence);
            pair(anchor[0], anchor[1], confidence, true);
            prevClean = anchor[0];
            prevDirty = anchor[1];
        }
        diff(prevClean + 1, cleanTo, prevDirty + 1, dirtyTo, cleanKey, dirtyKey, confidence);
    }

    private void lcs(int cleanFrom, int cleanTo, int dirtyFrom, int dirtyTo, IntFunction<Object> cleanKey,
            IntFunction<Object> dirtyKey, Confidence confidence) {
        int n = cleanTo - cleanFrom;
        int m = dirtyTo - dirtyFrom;
        if ((long) n * m > MAX_LCS_CELLS) {
            return;
        }
        int[][] table = new int[n + 1][m + 1];
        for (int i = n - 1; i >= 0; i--) {
            for (int j = m - 1; j >= 0; j--) {
                table[i][j] = cleanKey.apply(cleanFrom + i).equals(dirtyKey.apply(dirtyFrom + j))
                        ? table[i + 1][j + 1] + 1
                        : Math.max(table[i + 1][j], table[i][j + 1]);
            }
        }
        int i = 0;
        int j = 0;
        while (i < n && j < m) {
            if (cleanKey.apply(cleanFrom + i).equals(dirtyKey.apply(dirtyFrom + j))) {
                pair(cleanFrom + i++, dirtyFrom + j++, confidence, true);
            } else if (table[i + 1][j] >= table[i][j + 1]) {
                i++;
            } else {
                j++;
            }
        }
    }

    private static List<int[]> longestIncreasing(List<int[]> pairs) {
        int[] tails = new int[pairs.size()];
        int[] previous = new int[pairs.size()];
        int length = 0;
        for (int i = 0; i < pairs.size(); i++) {
            int value = pairs.get(i)[1];
            int lo = 0;
            int hi = length;
            while (lo < hi) {
                int mid = (lo + hi) >>> 1;
                if (pairs.get(tails[mid])[1] < value)
                    lo = mid + 1;
                else
                    hi = mid;
            }
            previous[i] = lo > 0 ? tails[lo - 1] : -1;
            tails[lo] = i;
            if (lo == length)
                length++;
        }
        List<int[]> result = new ArrayList<>();
        for (int i = length > 0 ? tails[length - 1] : -1; i != -1; i = previous[i]) {
            result.add(pairs.get(i));
        }
        return result.reversed();
    }

    private void pair(int cleanIndex, int dirtyIndex, Confidence confidence, boolean inOrder) {
        if (this.pairings.containsKey(cleanIndex) || this.reverse.containsKey(dirtyIndex)) {
            return;
        }
        Confidence actual = confidence == Confidence.FINGERPRINT && inOrder
                && this.cleanPrints[cleanIndex].equals(this.dirtyPrints[dirtyIndex])
                        ? Confidence.EXACT
                        : confidence;
        this.pairings.put(cleanIndex, new Pairing(dirtyIndex, actual, inOrder));
        this.reverse.put(dirtyIndex, cleanIndex);
    }

    private static List<AbstractInsnNode> realInsns(MethodNode method) {
        List<AbstractInsnNode> insns = new ArrayList<>();
        for (AbstractInsnNode insn : method.instructions) {
            if (!isPseudo(insn)) {
                insns.add(insn);
            }
        }
        return insns;
    }

    private static boolean isPseudo(AbstractInsnNode insn) {
        return insn instanceof LabelNode || insn instanceof LineNumberNode || insn instanceof FrameNode;
    }

    private static Fingerprint[] fingerprints(DataFlow flow, List<AbstractInsnNode> insns, boolean preserveLocalSlots) {
        Fingerprint[] prints = new Fingerprint[insns.size()];
        boolean analyzable = true;
        for (int i = 0; i < insns.size(); i++) {
            AbstractInsnNode insn = insns.get(i);
            List<String> producers = List.of();
            if (analyzable) {
                try {
                    producers = flow.operands(insn).stream()
                            .map(value -> describeProducers(value, preserveLocalSlots))
                            .toList();
                } catch (RuntimeException e) {
                    analyzable = false;
                }
            }
            prints[i] = new Fingerprint(describe(insn, preserveLocalSlots), producers);
        }
        return prints;
    }

    private static String describeProducers(SourceValue value, boolean preserveLocalSlots) {
        return value.insns.size() == 1 ? describe(value.insns.iterator().next(), preserveLocalSlots) : "*";
    }

    private static String describe(AbstractInsnNode insn, boolean preserveLocalSlots) {
        int op = insn.getOpcode();
        return switch (insn) {
            case VarInsnNode n when preserveLocalSlots -> op + " " + n.var;
            case MethodInsnNode m -> op + " " + m.owner + "." + m.name + m.desc;
            case FieldInsnNode f -> op + " " + f.owner + "." + f.name + ":" + f.desc;
            case TypeInsnNode t -> op + " " + t.desc;
            case LdcInsnNode l -> "LDC " + l.cst.getClass().getSimpleName() + " " + l.cst;
            case IntInsnNode n -> op + " " + n.operand;
            case IincInsnNode n when preserveLocalSlots -> "IINC " + n.var + " " + n.incr;
            case IincInsnNode n -> "IINC " + n.incr;
            case MultiANewArrayInsnNode n -> op + " " + n.desc + " " + n.dims;
            case TableSwitchInsnNode n -> op + " " + n.min + ".." + n.max;
            case LookupSwitchInsnNode n -> op + " " + n.keys;
            case InvokeDynamicInsnNode n -> op + " " + n.name + n.desc + " " + n.bsm.getName() + " "
                    + Arrays.stream(n.bsmArgs)
                            .map(arg -> arg instanceof Handle handle ? handle.getDesc() : String.valueOf(arg))
                            .toList();
            default -> String.valueOf(op);
        };
    }
}
