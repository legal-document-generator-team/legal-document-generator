param(
    [string]$Java = "java",
    [string]$Jar = "server/target/legal-document-generator-0.0.1-SNAPSHOT.jar"
)

$required = @(
    "LEGAL_DB_URL",
    "LEGAL_DB_USER",
    "LEGAL_DB_PASSWORD",
    "LEGAL_TLS_KEYSTORE",
    "LEGAL_TLS_KEYSTORE_PASSWORD",
    "LEGAL_TLS_TRUSTSTORE",
    "LEGAL_TLS_TRUSTSTORE_PASSWORD",
    "LEGAL_LAN_ADDRESS",
    "LEGAL_LAN_PORT"
)

foreach ($name in $required) {
    if ([string]::IsNullOrWhiteSpace([Environment]::GetEnvironmentVariable($name))) {
        throw "Missing required environment variable: $name"
    }
}

$arguments = @(
    "-Djavax.net.ssl.trustStore=$env:LEGAL_TLS_TRUSTSTORE",
    "-Djavax.net.ssl.trustStorePassword=$env:LEGAL_TLS_TRUSTSTORE_PASSWORD",
    "-jar", $Jar,
    "--spring.config.additional-location=optional:file:./server/src/main/resources/application-lan.properties"
)

Write-Host "Starting D01 LAN entry on https://$($env:LEGAL_LAN_ADDRESS):$($env:LEGAL_LAN_PORT)"
& $Java @arguments
