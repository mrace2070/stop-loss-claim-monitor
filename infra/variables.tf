variable "project_id" {
  description = "GCP project that hosts every resource."
  type        = string
}

variable "region" {
  description = "Region for Cloud Run, Cloud SQL and Artifact Registry."
  type        = string
  default     = "europe-west2"
}

variable "backend_image" {
  description = "Backend image, e.g. europe-west2-docker.pkg.dev/<project>/stoploss/backend:<tag>."
  type        = string
}

variable "frontend_image" {
  description = "Frontend image, e.g. europe-west2-docker.pkg.dev/<project>/stoploss/frontend:<tag>."
  type        = string
}
