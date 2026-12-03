# Auditoría de descargas v8 (antes de la corrección)

| Archivo | Causa | Consecuencia |
| --- | --- | --- |
| playback/Downloads.kt, DownloadWorker | resolve admite aciertos de caché y se pierde contentLength al extraer la URL. No se vuelve a resolver al recibir 403/410. | Un reintento puede repetir una URL revocada. |
| playback/Downloads.kt, DownloadWorker | COMPLETED depende de que CacheWriter regrese y del último callback, sin cotejar longitud ni cobertura desde cero. | Un EOF prematuro puede pasar por una descarga completa. |
| playback/Downloads.kt, DownloadRepositoryImpl | REPLACE reinicia incluso canciones activas. La eliminación cancela asíncronamente y borra mientras el escritor puede estar cerrando. | Progreso perdido, carreras y fragmentos huérfanos. |
| playback/Downloads.kt | No hay pausa ni comprobación de espacio. La restricción es siempre CONNECTED. Los reintentos conservan el estado descargando. | No se distingue la espera, el disco lleno ni la preferencia de red. |
| playback/Downloads.kt | El fallo de setForeground se ignora y todas las notificaciones comparten identificador y progreso indeterminado. | Las descargas simultáneas se ocultan entre sí. |
| playback/Downloads.kt | Se inserta la fila antes de persistir el trabajo y no hay reconciliación. | Un cierre entre las operaciones deja una entrada en cola sin trabajo. |
| playback/PlayerFactory.kt | La consulta precede a la resolución, pero también consume parciales de descarga antes del streaming de otra calidad. | Se pueden concatenar dos representaciones distintas. La precarga depende de que exista la longitud en los metadatos Media3. |
| playback/Downloads.kt | Se guarda la ficha en Room con URL remota y no se solicita la letra. | Portada y letra pueden faltar en modo avión. |
| core/ui/SongMenu.kt, feature/library/Library.kt | Un fallo solo permite quitar. Pendientes y activos comparten porcentaje, sin controles de pausa ni total ocupado. | No se puede gestionar la cola desde Biblioteca. |

Álbum y playlist envían las canciones de la página al repositorio y artista envía sus canciones populares. Los tres leen la calidad de descarga configurada. WorkManager ya persiste las solicitudes aceptadas y el manifiesto declara dataSync. Room v5 guarda estado y calidad como texto.

Al seguir la lista remota hasta InnerTubeClient.playlist se detectó otro límite: la vista carga hasta unas 500 canciones y conserva un token; PlaylistViewModel.Download ignora esa continuación y encola solo lo visible.
