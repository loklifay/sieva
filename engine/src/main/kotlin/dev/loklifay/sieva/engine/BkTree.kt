package dev.loklifay.sieva.engine

/**
 * BK-tree over perceptual hashes with the Hamming metric. Items are caller-owned non-negative indices.
 * Items with an identical hash share one node. A node emptied by [remove] stays in place to route searches.
 */
class BkTree {
    private class Node(val hash: PerceptualHash, var firstIndex: Int) {
        var moreIndices: ArrayList<Int>? = null
        var children: HashMap<Int, Node>? = null

        fun addIndex(index: Int) {
            if (firstIndex == NONE) {
                firstIndex = index
            } else {
                (moreIndices ?: ArrayList<Int>(1).also { moreIndices = it }).add(index)
            }
        }

        /** Keeps the remaining indices in insertion order. */
        fun removeIndex(index: Int): Boolean {
            val more = moreIndices
            if (firstIndex == index) {
                firstIndex = if (more.isNullOrEmpty()) NONE else more.removeAt(0)
                return true
            }
            return more?.remove(index) ?: false
        }

        inline fun forEachIndex(action: (Int) -> Unit) {
            if (firstIndex == NONE) return
            action(firstIndex)
            moreIndices?.forEach(action)
        }
    }

    private var root: Node? = null

    fun add(index: Int, hash: PerceptualHash) {
        require(index >= 0) { "index must be non-negative: $index" }
        val start = root
        if (start == null) {
            root = Node(hash, index)
            return
        }
        var node: Node = start
        while (true) {
            val distance = node.hash.distanceTo(hash)
            if (distance == 0) {
                node.addIndex(index)
                return
            }
            val children = node.children ?: HashMap<Int, Node>().also { node.children = it }
            val child = children[distance]
            if (child == null) {
                children[distance] = Node(hash, index)
                return
            }
            node = child
        }
    }

    /** Removes [index] stored under [hash]. Returns false when it is not in the tree. */
    fun remove(index: Int, hash: PerceptualHash): Boolean {
        var node: Node = root ?: return false
        while (true) {
            val distance = node.hash.distanceTo(hash)
            if (distance == 0) return node.removeIndex(index)
            node = node.children?.get(distance) ?: return false
        }
    }

    /** Visits every stored index whose hash is within [maxDistance] of [hash], with its distance. */
    fun search(hash: PerceptualHash, maxDistance: Int, visit: (index: Int, distance: Int) -> Unit) {
        val start = root ?: return
        val stack = ArrayDeque<Node>()
        stack.addLast(start)
        while (stack.isNotEmpty()) {
            val node = stack.removeLast()
            val distance = node.hash.distanceTo(hash)
            if (distance <= maxDistance) node.forEachIndex { visit(it, distance) }
            val children = node.children ?: continue
            val low = distance - maxDistance
            val high = distance + maxDistance
            for ((key, child) in children) {
                if (key in low..high) stack.addLast(child)
            }
        }
    }

    private companion object {
        const val NONE = -1
    }
}
