output "frontend_url" {
  description = "Public HTTPS URL of the app."
  value       = google_cloud_run_v2_service.frontend.uri
}

output "backend_url" {
  description = "Public HTTPS URL of the API."
  value       = google_cloud_run_v2_service.backend.uri
}

output "db_private_ip" {
  description = "Private IP of the Cloud SQL instance (reachable only inside the VPC)."
  value       = google_sql_database_instance.main.private_ip_address
}
