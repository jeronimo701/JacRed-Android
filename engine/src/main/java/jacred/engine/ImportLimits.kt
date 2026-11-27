package jacred.engine

data class ImportLimits(val download:Long=512L*1024*1024,val decoded:Long=4L*1024*1024*1024,val rows:Long=2_000_000){
 companion object {
  val labels=arrayOf("Небольшая · загрузка 512 МиБ / 2 млн записей","Средняя · загрузка 2 ГиБ / 10 млн записей","Большая · загрузка 8 ГиБ / 30 млн записей")
  fun profile(id:Int)=when(id){1->ImportLimits(2L*1024*1024*1024,16L*1024*1024*1024,10_000_000);2->ImportLimits(8L*1024*1024*1024,64L*1024*1024*1024,30_000_000);else->ImportLimits()}
 }
}
