FROM golang:1.24 AS v1
WORKDIR /app
COPY go.mod go.sum ./
RUN go mod download
COPY main.go ./
RUN GOMAXPROCS=2 go build -o /server
EXPOSE 8080
CMD ["/server"]
