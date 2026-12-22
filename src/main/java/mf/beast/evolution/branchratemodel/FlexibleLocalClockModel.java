package mf.beast.evolution.branchratemodel;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import beast.base.core.Citation;
import beast.base.core.Description;
import beast.base.core.Input;
import beast.base.evolution.branchratemodel.BranchRateModel;
import beast.base.evolution.tree.Node;
import beast.base.evolution.tree.Tree;
import beast.base.spec.evolution.branchratemodel.Base;

@Description("Defines a flexible local clock model.")
@Citation(value = "Fourment M and Darling AE (2018) Local and relaxed clocks: the best of both worlds\n"
        + "  PeerJ 6:e5140", DOI = "10.7717/peerj.5140", year = 2018, firstAuthorSurname = "fourment")
public class FlexibleLocalClockModel extends Base {

    public Input<LineageRateModel> rootRateModelInput = new Input<LineageRateModel>("rootClockModel",
            "the branch rate model for branches that do not belong to a local clock.", Input.Validate.REQUIRED);
    public Input<List<CladeRateModel>> cladeRateModelInputs = new Input<List<CladeRateModel>>("cladeClockModel",
            "List of clades containing a rate (strict or UC relaxed clock).", new ArrayList<CladeRateModel>());

    public Input<Tree> treeInput = new Input<Tree>("tree", "the tree this local clock is associated with.",
            Input.Validate.REQUIRED);

    private LineageRateModel rootRateModel;
    private List<CladeRateModel> cladeRateModels;
    Tree tree;

    private Map<Integer, BranchRateModel> nodeClockMap = new HashMap<Integer, BranchRateModel>();

    private Map<Integer, BranchRateModel> nodeClockMapStored = new HashMap<Integer, BranchRateModel>();

    @Override
    protected boolean requiresRecalculation() {
        if (isStrictClockLineage(rootRateModel) && isStrictClockClade(cladeRateModels)) {
            // update node indices for strict clock models only
            updateNodeIndex();
        }
        return true;
    }

    @Override
    protected void store() {
        // store nodeClockMap
        nodeClockMapStored = nodeClockMap;
        super.store();
    }

    @Override
    protected void restore() {
        // restore nodeClockMap
        nodeClockMap = nodeClockMapStored;
        super.restore();
    }

    public void updateNodeIndex() {
        cladeRateModels = cladeRateModelInputs.get();
        rootRateModel = rootRateModelInput.get();

        nodeClockMap = new HashMap<Integer, BranchRateModel>();
        nodeClockMap.put(tree.getRoot().getNr(), rootRateModel);
        postorderTraverse(tree.getRoot());
        preorderTraverse(tree.getRoot());
        // node assignments
        Set<Node> nodes = new HashSet<Node>();
        for (Integer nodeNr : nodeClockMap.keySet()) {
            if (nodeClockMap.get(nodeNr).equals(rootRateModel) && nodeNr != tree.getRoot().getNr()) {
                Node node = tree.getNode(nodeNr);
                nodes.add(node);
            }
        }
        rootRateModel.initializeNodeAssignment(nodes);
    }

    private boolean isStrictClockLineage(LineageRateModel model) {
        return model instanceof StrictLineageClockModel;
    }

    private boolean isStrictClockClade(List<CladeRateModel> cladeList) {
        for (CladeRateModel model : cladeList) {
            if (!(model instanceof StrictCladeModel)) {
                return false;
            }
        }
        return true;
    }

    @Override
    public void initAndValidate() {
        tree = treeInput.get();
        cladeRateModels = cladeRateModelInputs.get();
        rootRateModel = rootRateModelInput.get();

        nodeClockMap.put(tree.getRoot().getNr(), rootRateModel);
        postorderTraverse(tree.getRoot());
        preorderTraverse(tree.getRoot());

        Set<Node> nodes = new HashSet<Node>();
        for (Integer nodeNr : nodeClockMap.keySet()) {
            if (nodeClockMap.get(nodeNr).equals(rootRateModel) && nodeNr != tree.getRoot().getNr()) {
                Node node = tree.getNode(nodeNr);
                nodes.add(node);
            }
        }

        rootRateModel.initializeNodeAssignment(nodes);
    }

    @Override
    public double getRateForBranch(Node node) {
        if (node.isRoot()) {
            return 1;
        }

        BranchRateModel clock = nodeClockMap.get(node.getNr());
        return clock.getRateForBranch(node);
    }

    // For each taxon set of each cladeRateModel: its model, its index within the model, its size, and which
    // tips (by node number) belong to it. Built once: a tip keeps its node number and name when the tree changes.
    private CladeRateModel[] setModel;
    private int[] setIndex, setSize;
    private boolean[][] tipInSet;

    private void indexTaxonSets() {
        int count = 0;
        for (CladeRateModel rateModel : cladeRateModels) {
            count += rateModel.getTaxonSetCount();
        }
        setModel = new CladeRateModel[count];
        setIndex = new int[count];
        setSize = new int[count];
        tipInSet = new boolean[count][tree.getLeafNodeCount()];
        int k = 0;
        for (CladeRateModel rateModel : cladeRateModels) {
            for (int i = 0; i < rateModel.getTaxonSetCount(); i++, k++) {
                Set<String> names = rateModel.getTaxonSet(i).getTaxaNames();
                setModel[k] = rateModel;
                setIndex[k] = i;
                setSize[k] = names.size();
                for (int tip = 0; tip < tree.getLeafNodeCount(); tip++) {
                    tipInSet[k][tip] = names.contains(tree.getNode(tip).getID());
                }
            }
        }
    }

    // Set up nodeClockMap for every MRCA node of each cladeRateModel
    // Other nodes are set up in preorderTraverse
    //
    // A node is the MRCA of a taxon set when the tips below it are exactly the set: as many tips below it as
    // the set has taxa, all of them in the set. Counting replaces building and comparing sets of names at
    // every node, which was the main cost of a step of the chain. The first matching set in the order of the
    // cladeRateModels wins, as before.
    private void postorderTraverse(Node node) {
        if (setModel == null) {
            indexTaxonSets();
        }
        countBelow(node, new int[setModel.length]);
    }

    private int countBelow(Node node, int[] members) {
        int tips;
        if (node.isLeaf()) {
            tips = 1;
            for (int k = 0; k < setModel.length; k++) {
                members[k] = tipInSet[k][node.getNr()] ? 1 : 0;
            }
        } else {
            tips = 0;
            java.util.Arrays.fill(members, 0);
            int[] below = new int[setModel.length];
            for (int i = 0; i < node.getChildCount(); i++) {
                tips += countBelow(node.getChild(i), below);
                for (int k = 0; k < setModel.length; k++) {
                    members[k] += below[k];
                }
            }
        }
        if (node.isLeaf() || !node.isRoot()) {
            for (int k = 0; k < setModel.length; k++) {
                if (members[k] == tips && setSize[k] == tips) {
                    // Here starts a new clock. For a single tip includeStem is not checked since it is
                    // assumed to be true (otherwise the cladeRateModel is useless)
                    if (node.isLeaf() || setModel[k].includeStem(setIndex[k])) {
                        nodeClockMap.put(node.getNr(), setModel[k]);
                    }
                    // node will inherit its clock AND its children get the same new clock
                    else {
                        for (int j = 0; j < node.getChildCount(); j++) {
                            nodeClockMap.put(node.getChild(j).getNr(), setModel[k]);
                        }
                    }
                    break;
                }
            }
        }
        return tips;
    }

    // Set up nodeClockMap for other nodes by inheriting the parent rate model
    private void preorderTraverse(Node node) {

        if (!nodeClockMap.containsKey(node.getNr())) {
            nodeClockMap.put(node.getNr(), nodeClockMap.get(node.getParent().getNr()));
        }
        if (!node.isLeaf()) {
            for (int i = 0; i < node.getChildCount(); i++) {
                preorderTraverse(node.getChild(i));
            }
        }
    }

    public Map<Integer, BranchRateModel> getClockMap() {
        return nodeClockMap;
    }

    // Number of local clock + ancestral clock
    public int getNumberOfClocks() {
        return cladeRateModels.size() + 1;
    }

    public List<CladeRateModel> getCladeRateModels() {
        return cladeRateModels;
    }

    public LineageRateModel getRootRateModel() {
        return rootRateModel;
    }
}
