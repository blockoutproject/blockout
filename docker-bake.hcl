variable "IMAGE_PREFIX" {
  default = "blockout-app"
}

variable "IMAGE_TAG" {
  default = "local"
}

variable "REVISION" {
  default = "local"
}

group "default" {
  targets = ["backend", "collector", "migrations"]
}

target "app" {
  context   = "."
  platforms = ["linux/amd64"]
  target    = "runtime"
  labels    = { "org.opencontainers.image.revision" = REVISION }
}

target "backend" {
  inherits   = ["app"]
  dockerfile = "apps/backend/Dockerfile"
  tags       = ["${IMAGE_PREFIX}-backend:${IMAGE_TAG}"]
}

target "migrations" {
  inherits = ["backend"]
  target   = "migrations"
  tags     = ["${IMAGE_PREFIX}-backend-migrations:${IMAGE_TAG}"]
}

target "collector" {
  inherits   = ["app"]
  dockerfile = "apps/collector/Dockerfile"
  tags       = ["${IMAGE_PREFIX}-collector:${IMAGE_TAG}"]
}
