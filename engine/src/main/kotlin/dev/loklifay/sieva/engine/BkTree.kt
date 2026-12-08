package dev.loklifay.sieva.engine

/**
 * BK-tree over perceptual hashes with the Hamming metric. Items are caller-owned integer indices.
 * Items with an identical hash share one node.
 */
class BkTree {
    private class Node(val hash: PerceptualHash) {
        val indices = ArrayList<Int>(1)
        val children = HashMap<Int, Node>()
    }

    private var root: Node? = null

    fun add(index: Int, hash: PerceptualHash) {
        val start = root
        if (start == null) {
            root = Node(hash).also { it.indices.add(index) }
            return
        }
        var node: Node = start
        while (true) {
            val distance = node.hash.distanceTo(hash)
            if (distance == 0) {
                node.indices.add(index)
                return
            }
            val child = node.children[distance]
            if (child == null) {
                node.children[distance] = Node(hash).also { it.indices.add(index) }
                return
            }
            node = child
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
            if (distance <= maxDistance) {
                for (index in node.indices) visit(index, distance)
            }
            val low = distance - maxDistance
            val high = distance + maxDistance
            for ((key, child) in node.children) {
                if (key in low..high) stack.addLast(child)
            }
        }
    }
}
