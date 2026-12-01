# Implementación de los pasos 5 y 6

## Paso 5: almacenamiento y sincronización

- Se incorporó Room mediante `GardenDatabase`, `LocalDao` y entidades locales.
- Las lecturas físicas recibidas desde BLE se guardan con fecha, sensor, porcentaje y origen `REAL`.
- Las lecturas de demostración, cuando se ejecuta explícitamente la función de simulación, se guardan como `SIMULATED` y no se envían a la nube.
- Las alertas se guardan localmente y se recuperan al iniciar la aplicación.
- WorkManager programa la sincronización cuando existe conectividad de red.
- `FirestoreSyncWorker` envía lecturas reales y alertas a las colecciones del usuario autenticado. Los registros se marcan como sincronizados después de confirmar la escritura.
- Cada registro conserva el UID propietario para impedir que los datos pendientes de una cuenta se envíen a otra.

### Requisito externo pendiente

La sincronización remota requiere que el propietario del proyecto Firebase habilite Cloud Firestore y despliegue el archivo `firestore.rules`. Sin ese acceso, la persistencia local funciona, pero la subida remota no se puede validar.

## Paso 6: controles de seguridad

- Se mantiene Firebase Authentication; no se incorporan credenciales fijas al código.
- Se conserva la solicitud en tiempo de ejecución de permisos Bluetooth modernos.
- Se valida que las lecturas físicas estén entre 0 y 100 antes de aceptarlas.
- Firestore se organiza por UID y las reglas restringen el acceso al propietario.
- Se deshabilitó la copia de seguridad automática de la aplicación para evitar que la base de datos local se incluya en respaldos del sistema.
- Se deshabilitó el tráfico HTTP sin cifrar. Las comunicaciones con Firebase utilizan HTTPS/TLS.

### Limitaciones conocidas

- La base Room está protegida por el aislamiento de aplicaciones de Android, pero no utiliza cifrado de base de datos a nivel de archivo.
- El protocolo BLE del firmware recibido no implementa autenticación ni cifrado de aplicación. Para proteger el enlace BLE se necesita coordinación con el firmware y configuración de seguridad/emparejamiento del dispositivo.
- La sincronización Firestore y sus reglas no pueden considerarse verificadas hasta que el dueño de Firebase habilite el servicio y pruebe las reglas.
- No se afirma certificación ISO. Se implementan controles técnicos relacionados con confidencialidad, integridad, autenticación y control de acceso.

## Pruebas sugeridas

1. Iniciar sesión y abrir el panel.
2. Comprobar que los sensores de ejemplo muestran la etiqueta de datos simulados.
3. Comprobar que Arduino muestra que está esperando una lectura hasta recibir una medición BLE válida.
4. Cuando el DHT11 funcione, comprobar que una lectura entre 0 y 100 aparece como lectura real y se guarda en Room.
5. Cerrar y volver a abrir la aplicación; comprobar que el último valor y el historial local se restauran.
6. Desactivar Internet, generar una lectura real y comprobar que queda pendiente.
7. Recuperar Internet con Firestore habilitado y reglas desplegadas; comprobar que WorkManager sincroniza el registro y deja de estar pendiente.
8. Probar que una cuenta no puede leer los documentos de otra cuenta.

## Nota sobre la validación

La compilación y las pruebas en dispositivo deben ejecutarse en Android Studio con acceso a Internet para descargar Gradle y las dependencias. La máquina de preparación no pudo descargar Gradle por falta de conectividad, por lo que este paquete no se presenta como compilado o probado en dispositivo.
