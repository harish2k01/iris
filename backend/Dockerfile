FROM golang:1.26-alpine AS build
WORKDIR /src
COPY go.mod go.sum ./
COPY *.go ./
COPY icons.json ./
ARG VERSION=dev
RUN go test ./... && CGO_ENABLED=0 go build -trimpath -ldflags="-s -w -X main.version=${VERSION}" -o /server .
FROM gcr.io/distroless/static-debian12:nonroot
COPY --from=build /server /server
USER 65532:65532
EXPOSE 8080
ENTRYPOINT ["/server"]
