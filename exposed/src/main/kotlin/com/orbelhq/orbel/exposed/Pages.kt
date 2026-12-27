package com.orbelhq.orbel.exposed

import com.orbelhq.orbel.data.Page
import com.orbelhq.orbel.data.PageRequest
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.jdbc.Query

/**
 * One page of the rows, and how many there are: `UsersTable.selectAll().orderBy(UsersTable.id).page(request).map(::userOf)`. The
 * query has no limit of its own.
 */
public fun Query.page(request: PageRequest): Page<ResultRow> {
    require(limit == null && offset == 0L) { "The page sets the limit and the offset of the query." }
    val total = copy().count()
    val isPastTheEnd = request.number > 1 && request.offset >= total
    return Page(if (isPastTheEnd) emptyList() else copy().limit(request.size).offset(request.offset).toList(), request, total)
}
