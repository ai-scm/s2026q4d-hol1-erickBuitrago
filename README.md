# Arquitectura Serverless de Procesamiento y Consulta de Datos (S3 + Lambda + Glue + Athena)

Este documento describe el flujo de un pipeline de datos *serverless* en AWS diseñado para ingerir archivos CSV, transformarlos a formato JSON registro por registro, catalogar los datos automáticamente y habilitar consultas mediante SQL.

---

## 1. Flujo General de la Arquitectura

1. **Ingesta (S3 Origen):** Se sube un archivo `.csv` a un bucket de Amazon S3.
2. **Procesamiento (AWS Lambda):** La subida del archivo dispara un evento que ejecuta una función Lambda. Esta lee el CSV, itera sobre cada fila y genera un archivo `.json` individual por cada registro.
3. **Almacenamiento Procesado (S3 Destino):** Cada archivo JSON generado es almacenado en un segundo bucket de S3.
4. **Catalogación (AWS Glue):** Un *Crawler* escanea los archivos JSON en el S3 destino, infiere su esquema y crea/actualiza la metadata en una base de datos y tabla del Data Catalog.
5. **Consulta (Amazon Athena):** Se ejecutan consultas SQL estándar directamente sobre la tabla catalogada para analizar los datos.

---

## 2. Transformación de Datos (CSV a JSON)

La función **AWS Lambda** actúa como el motor de transformación (ETL ligero). Al detectar el evento `s3:ObjectCreated:*`, descompone el archivo plano en objetos estructurados independientes.

### Ejemplo de Entrada (Archivo CSV)
Representación de una fila dentro del archivo CSV subido al bucket de origen:

| user_id | name | country | city | role | department | education | age | gender | marital_status | experience_years | skills | languages | hobbies | salary | email | phone |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| 1 | Molly Morgan | Burundi | North Shannonside | Engineer | Marketing | PhD | 54 | Male | Single | 13 | C++ | Chinese, French | Sports, Traveling | 129934.96 | jamesjames@example.org | 672-401-8174x15626 |

### Ejemplo de Salida (Archivo JSON generado)
Por cada fila iterada, la Lambda guarda un archivo `.json` individual en el bucket de destino con la siguiente estructura:

```json
{
  "user_id": "1",
  "name": "Molly Morgan",
  "country": "Burundi",
  "city": "North Shannonside",
  "role": "Engineer",
  "department": "Marketing",
  "education": "PhD",
  "age": "54",
  "gender": "Male",
  "marital_status": "Single",
  "experience_years": "13",
  "skills": "C++",
  "languages": "Chinese, French",
  "hobbies": "Sports, Traveling",
  "salary": "129934.96",
  "email": "jamesjames@example.org",
  "phone": "672-401-8174x15626"
}
```

---

## 3. Catalogación con AWS Glue

### ¿Qué es AWS Glue?
Es un servicio de integración de datos *serverless* que facilita descubrir, preparar y combinar datos para análisis y aprendizaje automático. Cuenta con el **AWS Glue Data Catalog**, un repositorio centralizado de metadatos.

### Uso de los Crawlers en este flujo
Un **Glue Crawler** es un rastreador automatizado que se conecta al bucket de S3 donde están los archivos JSON. Su función aquí es:
* Leer la estructura de los archivos JSON generados por la Lambda.
* Inferir automáticamente el esquema (nombres de columnas y tipos de datos como `string`, `int`, etc.).
* Crear una **Base de Datos** lógica y una **Tabla** dentro del Data Catalog que apunta directamente a la ruta de S3, dejando los datos listos para ser consultados sin necesidad de moverlos.

---

## 4. Consultas con Amazon Athena

### ¿Qué es Amazon Athena?
Es un servicio de consultas interactivas *serverless* que permite analizar datos directamente en Amazon S3 utilizando **SQL estándar**, sin necesidad de administrar servidores ni cargar los datos en una base de datos tradicional (pagas solo por las consultas que ejecutas).

### Uso en este flujo
Athena se conecta directamente al **AWS Glue Data Catalog** creado en el paso anterior. Gracias a la tabla generada por el Crawler, puedes ejecutar consultas SQL sobre todos los archivos JSON almacenados en S3 como si fueran una base de datos relacional convencional:

```sql
SELECT name, role, department, salary 
FROM "nombre_base_datos"."nombre_tabla" 
WHERE country = 'Burundi';
```
