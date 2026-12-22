FROM eclipse-temurin:25

# Pick up Ubuntu security updates released after the base image was built
RUN apt-get update -y && apt-get upgrade -y && rm -rf /var/lib/apt/lists/*
