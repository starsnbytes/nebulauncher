package dev.nebulauncher.wayland

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubsurfaceNestingTest {
    private class Node(
        val parent: Node? = null,
    )

    private fun chain(length: Int): List<Node> = generateSequence(Node()) { Node(it) }.take(length).toList()

    @Test fun shallowParentAcceptsNewChild() {
        val nodes = chain(5)
        assertFalse(nestingRejected(nodes.last(), Node(), Node::parent))
    }

    @Test fun childThatIsAnAncestorOfParentIsRejected() {
        val nodes = chain(5)
        assertTrue(nestingRejected(nodes.last(), nodes.first(), Node::parent))
        assertTrue(nestingRejected(nodes[2], nodes[2], Node::parent))
    }

    @Test fun parentNestedPastTheLimitIsRejected() {
        assertFalse(nestingRejected(chain(MAX_NESTING).last(), Node(), Node::parent))
        assertTrue(nestingRejected(chain(MAX_NESTING + 1).last(), Node(), Node::parent))
    }

    @Test fun hugeChainIsRejectedWithoutWalkingIt() {
        assertTrue(nestingRejected(chain(100_000).last(), Node(), Node::parent))
    }
}
