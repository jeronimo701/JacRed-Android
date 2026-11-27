package jacred.engine

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import jacred.core.Query
import java.io.*
import java.security.MessageDigest

class LocalIndex(context:Context){
    private val dir=File(context.filesDir,"catalog").apply{mkdirs()}
    private val active=File(dir,"catalog.sqlite")
    private val stage=File(dir,"catalog-stage.sqlite")
    data class Info(val count:Long,val bytes:Long,val imported:Long)
    @Synchronized fun info():Info?=readInfo(active)
    private fun readInfo(file:File):Info?=if(!file.exists())null else runCatching{SQLiteDatabase.openDatabase(file.path,null,SQLiteDatabase.OPEN_READONLY).use{db->
        val count=db.rawQuery("SELECT total FROM metadata",null).use{it.moveToFirst();it.getLong(0)}
        Info(count,file.length(),file.lastModified())
    }}.getOrNull()
    @Synchronized fun search(query:String,cancel:Cancel):Batch{
        require(!Query.identifier(query)){"В FileDB нет каталога Кинопоиска/IMDb. Офлайн ищи по названию, по ID — в онлайн-режиме"}
        require(active.exists()){ "Локальная база ещё не подготовлена. Импортируй FileDB или переключись онлайн" }
        val hits=mutableListOf<Hit>();val match=Query.fts(query)
        SQLiteDatabase.openDatabase(active.path,null,SQLiteDatabase.OPEN_READONLY).use{db->
            db.rawQuery("SELECT title,link,tracker,bytes,seeds,quality,page,search,date FROM records JOIN lookup ON records.id=lookup.docid WHERE lookup MATCH ? ORDER BY seeds DESC LIMIT 2001",arrayOf(match)).use{r->
                while(r.moveToNext()){cancel.check();hits+=Hit(r.getString(0),r.getString(1),r.getString(2),r.getLong(3),r.getInt(4),r.getInt(5),r.getString(6),r.getString(7),r.getString(8))}
            }
        };return Batch(deduplicate(hits.take(2000)),hits.size>2000)
    }
    @Synchronized fun clear(){require(active.delete()||!active.exists()){ "Не удалось удалить индекс" }}
    fun import(input:InputStream,cancel:Cancel,limits:ImportLimits=ImportLimits(),progress:(Long,Long,String)->Unit):Info {
        listOf(stage,File(stage.path+"-journal"),File(stage.path+"-wal"),File(stage.path+"-shm")).forEach{if(it.exists()&&!it.delete())throw IOException("Не удалось очистить прерванный импорт")};var count=0L;var decoded=0L
        val db=SQLiteDatabase.openOrCreateDatabase(stage,null)
        try{
            db.rawQuery("PRAGMA journal_mode=DELETE",null).use{it.moveToFirst()};db.execSQL("PRAGMA synchronous=NORMAL")
            db.execSQL("CREATE TABLE records(id INTEGER PRIMARY KEY,uid TEXT UNIQUE,title TEXT,link TEXT,tracker TEXT,bytes INTEGER,seeds INTEGER,quality INTEGER,page TEXT,search TEXT,date TEXT)")
            db.execSQL("CREATE VIRTUAL TABLE lookup USING fts4(text,tokenize=unicode61)")
            db.execSQL("CREATE TABLE metadata(total INTEGER)")
            db.beginTransaction()
            fun emit(hit:Hit){
                cancel.check();if(++count>limits.rows)throw IOException("Достигнут лимит записей. Выбери больший профиль базы")
                if(count%50==0L&&dir.usableSpace<64L*1024*1024)throw IOException("Мало места: импорт остановлен с запасом 64 МиБ")
                val source=hit.tracker+"\u0000"+hit.page.ifBlank{hit.link.ifBlank{hit.title}}
                val uid=MessageDigest.getInstance("SHA-256").digest(source.toByteArray()).joinToString(""){"%02x".format(it)}
                val old=db.rawQuery("SELECT id FROM records WHERE uid=?",arrayOf(uid)).use{if(it.moveToFirst())it.getLong(0)else null}
                if(old!=null)db.execSQL("DELETE FROM lookup WHERE docid=?",arrayOf(old))
                val values=ContentValues().apply{put("uid",uid);put("title",hit.title);put("link",hit.link);put("tracker",hit.tracker);put("bytes",hit.bytes);put("seeds",hit.seeds);put("quality",hit.quality);put("page",hit.page);put("search",hit.searchText);put("date",hit.date)}
                val id=db.insertWithOnConflict("records",null,values,SQLiteDatabase.CONFLICT_REPLACE);if(id<0)throw IOException("Не удалось записать индекс; проверь свободное место")
                db.execSQL("INSERT INTO lookup(docid,text) VALUES(?,?)",arrayOf(id,Query.text(hit.searchText)))
                if(count%500==0L){db.setTransactionSuccessful();db.endTransaction();if(dir.usableSpace<64L*1024*1024)throw IOException("Мало места: нужно оставить не менее 64 МиБ");db.beginTransaction();progress(decoded,count,"Построение индекса")}
            }
            input.use{original->SnapshotReader(cancel,limits.decoded,{decoded=it}){source->
                Formats.document(source.reader(Charsets.UTF_8),cancel,::emit)
            }.read(original)}
            require(count>0){"В файле нет записей раздач. masterDb — каталог, импортируй gzip-JSON из Data/fdb или ZIP с этими файлами"}
            val unique=db.rawQuery("SELECT COUNT(*) FROM records",null).use{it.moveToFirst();it.getLong(0)}
            db.execSQL("INSERT INTO metadata(total) VALUES(?)",arrayOf(unique))
            db.setTransactionSuccessful();db.endTransaction();db.close();cancel.check()
            return synchronized(this){
                // Validate the closed staging database BEFORE the single atomic commit.
                // Android SELinux may forbid hard links in app data; no backup link is required.
                val ready=readInfo(stage)?:throw IOException("Новый индекс не открылся; прежний сохранён")
                cancel.check()
                android.system.Os.rename(stage.path,active.path)
                File(dir,"catalog-backup.sqlite").delete() // Legacy optional backup from 0.1.0.
                ready
            }
        }catch(e:Exception){if(db.isOpen){if(db.inTransaction())db.endTransaction();db.close()};stage.delete();throw e}
    }
}
