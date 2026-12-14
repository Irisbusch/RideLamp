package com.ikari.ridelamp

import android.content.Context
import com.amap.api.services.core.PoiItem
import com.amap.api.services.poisearch.PoiResult
import com.amap.api.services.poisearch.PoiSearch

class PoiSearcher(private val context: Context) {
    fun search(keyword: String, city: String, onResult: (Result<List<PoiChoice>>) -> Unit) {
        val query = PoiSearch.Query(keyword, "", city)
        query.pageSize = PAGE_SIZE
        val poiSearch = PoiSearch(context, query)
        poiSearch.setOnPoiSearchListener(object : PoiSearch.OnPoiSearchListener {
            override fun onPoiSearched(result: PoiResult?, code: Int) {
                if (code != SUCCESS_CODE) {
                    onResult(Result.failure(IllegalStateException("搜索失败，code=$code")))
                    return
                }
                val choices = result?.pois.orEmpty().mapNotNull { PoiChoice.from(it) }
                onResult(Result.success(choices))
            }

            override fun onPoiItemSearched(item: PoiItem?, code: Int) {}
        })
        poiSearch.searchPOIAsyn()
    }

    companion object {
        private const val PAGE_SIZE = 20
        private const val SUCCESS_CODE = 1000
    }
}
