#include <ArduinoBLE.h>

BLEService servicio("180A");

BLEByteCharacteristic comando(
  "2A57", BLERead | BLEWrite
);

void setup() {
  Serial.begin(9600);

  pinMode(LED_BUILTIN, OUTPUT);
  digitalWrite(LED_BUILTIN, LOW);

  if (!BLE.begin()) {
    Serial.println("Error de Bluetooth");
    while (1);
  }

  BLE.setLocalName("ArduinoIoT-Accion");
  BLE.setAdvertisedService(servicio);

  servicio.addCharacteristic(comando);
  BLE.addService(servicio);

  comando.writeValue(0);
  BLE.advertise();

  Serial.println("Bluetooth listo");
}

void loop() {
  BLE.poll();

  if (comando.written()) {

    if (comando.value() == 1) {
      digitalWrite(LED_BUILTIN, HIGH);
      Serial.println("LED encendido");

    } else if (comando.value() == 0) {
      digitalWrite(LED_BUILTIN, LOW);
      Serial.println("LED apagado");
    }
  }
}