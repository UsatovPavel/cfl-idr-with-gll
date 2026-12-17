package org.cfl_idr_with_gll

/** Keys of published facts are immutable. This primitive SAM avoids boxing on lookup. */
internal fun interface FactKeySource { fun keyOf(id: Int): Long }

/**
 * Sharded open addressing storing only fact ID+1. Full keys live in the parser's columns.
 * A new ID may be unpublished during putIfAbsent; publish it before the next operation.
 * Resizing and collision checks read only IDs which were already in the table.
 */
internal class FactIdIndex(private val keys: FactKeySource) {
    private class Bucket {
        var values=IntArray(16)
        var count=0
    }
    private val buckets=arrayOfNulls<Bucket>(64)
    var size=0
        private set
    /** Live primitive array payload only, excluding object headers and a resize's old array. */
    val payloadBytes:Long get()=buckets.sumOf { (it?.values?.size?:0)*4L }
    private fun hash(key:Long):Long {
        var h=key
        h=(h xor (h ushr 33))*-49064778989728563L
        h=(h xor (h ushr 33))*-4265267296055464877L
        return h xor (h ushr 33)
    }
    operator fun get(key:Long):Int {
        val h=hash(key);val bucket=buckets[(h ushr 58).toInt()]?:return -1
        var slot=h.toInt() and (bucket.values.size-1)
        while(bucket.values[slot]!=0) {
            val id=bucket.values[slot]-1
            if(keys.keyOf(id)==key)return id
            slot=(slot+1) and (bucket.values.size-1)
        }
        return -1
    }
    fun putIfAbsent(key:Long,value:Int):Int {
        require(value>=0&&value<Int.MAX_VALUE)
        val h=hash(key);val shard=(h ushr 58).toInt()
        val bucket=buckets[shard]?:Bucket().also { buckets[shard]=it }
        if(bucket.count.toLong()*10>=bucket.values.size.toLong()*7) {
            val old=bucket.values
            check(old.size<=(1 shl 28)) { "compact fact ID hash shard capacity exhausted" }
            val grown=IntArray(old.size*2)
            for(encoded in old)if(encoded!=0) {
                var slot=hash(keys.keyOf(encoded-1)).toInt() and (grown.size-1)
                while(grown[slot]!=0)slot=(slot+1) and (grown.size-1)
                grown[slot]=encoded
            }
            bucket.values=grown
        }
        var slot=h.toInt() and (bucket.values.size-1)
        while(bucket.values[slot]!=0) {
            val id=bucket.values[slot]-1
            if(keys.keyOf(id)==key)return id
            slot=(slot+1) and (bucket.values.size-1)
        }
        bucket.values[slot]=value+1;bucket.count++;size++
        return -1
    }
}
