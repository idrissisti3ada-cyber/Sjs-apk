package com.example.engine

import com.example.model.CodeMode
import com.example.model.FloatingTabUiState

data class PageAssignment(
    val pageId: Int,
    val code: String
)

data class DistributionPlan(
    val assignments: List<PageAssignment>,
    val nextLastProcessedPageId: Int?
)

object PageDistributionPlanner {

    fun planDistribution(
        codes: List<String>,
        tabs: List<FloatingTabUiState>,
        mode: CodeMode,
        lastProcessedPageId: Int?
    ): DistributionPlan {
        if (codes.isEmpty()) {
            return DistributionPlan(emptyList(), lastProcessedPageId)
        }

        val matchingTabs = tabs
            .filter { it.url.contains(mode.hostMatch, ignoreCase = true) }
            .sortedBy { it.pageId }

        if (matchingTabs.isEmpty()) {
            return DistributionPlan(emptyList(), lastProcessedPageId)
        }

        if (codes.size == 1) {
            val nextTab = if (lastProcessedPageId == null) {
                matchingTabs.first()
            } else {
                matchingTabs.firstOrNull { it.pageId > lastProcessedPageId }
                    ?: matchingTabs.first()
            }
            return DistributionPlan(
                assignments = listOf(PageAssignment(nextTab.pageId, codes.first())),
                nextLastProcessedPageId = nextTab.pageId
            )
        }

        // Multiple codes arriving together: 1 code per page up to matchingTabs.size, then stop
        val count = minOf(codes.size, matchingTabs.size)
        val assignments = ArrayList<PageAssignment>(count)
        for (i in 0 until count) {
            assignments.add(PageAssignment(matchingTabs[i].pageId, codes[i]))
        }
        return DistributionPlan(
            assignments = assignments,
            nextLastProcessedPageId = assignments.lastOrNull()?.pageId ?: lastProcessedPageId
        )
    }
}
