resource "random_password" "db" {
  length  = 32
  special = false
}

resource "google_sql_database_instance" "main" {
  name                = "stoploss-pg16"
  database_version    = "POSTGRES_16"
  region              = var.region
  deletion_protection = true

  settings {
    edition           = "ENTERPRISE"
    tier              = "db-custom-2-7680"
    availability_type = "REGIONAL" # standby in a second zone, automatic failover
    disk_autoresize   = true

    ip_configuration {
      ipv4_enabled    = false # private IP only: no internet path to health data
      private_network = google_compute_network.main.id
      ssl_mode        = "ENCRYPTED_ONLY"
    }

    backup_configuration {
      enabled                        = true
      point_in_time_recovery_enabled = true
    }
  }

  depends_on = [google_service_networking_connection.sql]
}

resource "google_sql_database" "app" {
  name     = "stoploss"
  instance = google_sql_database_instance.main.name
}

resource "google_sql_user" "app" {
  name     = "stoploss"
  instance = google_sql_database_instance.main.name
  password = random_password.db.result
}
