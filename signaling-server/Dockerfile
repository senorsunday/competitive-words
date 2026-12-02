FROM golang:1.24-alpine AS builder
WORKDIR /src
COPY go.mod .
COPY *.go .
RUN CGO_ENABLED=0 GOOS=linux go build -trimpath -ldflags="-s -w" -o /out/signaling-server .

FROM gcr.io/distroless/static-debian12:nonroot
COPY --from=builder /out/signaling-server /signaling-server
EXPOSE 8080
ENV PORT=8080
ENTRYPOINT ["/signaling-server"]
