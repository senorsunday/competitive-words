package main

import (
	"context"
	"log"
	"net/http"
	"os"
	"os/signal"
	"syscall"
	"time"
)

func main() {
	port := os.Getenv("PORT")
	if port == "" {
		port = "8080"
	}

	sigServer := NewSignalingServer(DefaultRoomTTL)
	sigServer.turnAlerts = newTurnAlerterFromEnv()
	httpServer := &http.Server{
		Addr:              ":" + port,
		Handler:           sigServer.Handler(),
		ReadHeaderTimeout: 10 * time.Second,
		ReadTimeout:       15 * time.Second,
		IdleTimeout:       60 * time.Second,
		MaxHeaderBytes:    16 * 1024,
	}

	stopCleanup := make(chan struct{})
	go func() {
		ticker := time.NewTicker(1 * time.Minute)
		defer ticker.Stop()
		for {
			select {
			case <-ticker.C:
				if n := sigServer.CleanupExpiredRooms(); n > 0 {
					log.Printf("cleaned up %d expired signaling rooms", n)
				}
				sigServer.PruneRateLimiters()
			case <-stopCleanup:
				return
			}
		}
	}()

	go func() {
		log.Printf("Competitive Words signaling server listening on :%s", port)
		if err := httpServer.ListenAndServe(); err != nil && err != http.ErrServerClosed {
			log.Fatalf("server error: %v", err)
		}
	}()

	sigCh := make(chan os.Signal, 1)
	signal.Notify(sigCh, syscall.SIGINT, syscall.SIGTERM)
	<-sigCh
	close(stopCleanup)

	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()
	// Stop the listener first, then drain the hijacked WebSocket connections within the same deadline.
	_ = httpServer.Shutdown(ctx)
	if err := sigServer.Shutdown(ctx); err != nil {
		log.Printf("forced close of remaining WebSocket connections: %v", err)
	}
}
