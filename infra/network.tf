# A private network so the database never needs a public IP. Cloud Run
# reaches it through the subnet below (direct VPC egress).

resource "google_compute_network" "main" {
  name                    = "stoploss-vpc"
  auto_create_subnetworks = false

  depends_on = [google_project_service.enabled]
}

resource "google_compute_subnetwork" "run_egress" {
  name                     = "stoploss-run-egress"
  network                  = google_compute_network.main.id
  region                   = var.region
  ip_cidr_range            = "10.10.0.0/24"
  private_ip_google_access = true
}

# IP range handed to Google's managed-services network, where Cloud SQL lives.
resource "google_compute_global_address" "sql_private_range" {
  name          = "stoploss-sql-private-range"
  purpose       = "VPC_PEERING"
  address_type  = "INTERNAL"
  prefix_length = 16
  network       = google_compute_network.main.id
}

resource "google_service_networking_connection" "sql" {
  network                 = google_compute_network.main.id
  service                 = "servicenetworking.googleapis.com"
  reserved_peering_ranges = [google_compute_global_address.sql_private_range.name]
}
