// Adds up one Google Books 1-gram file: lower-case words only, times printed since 1950.
// Usage: go run sum-ngrams.go <url> <output.tsv> <minimum count>
package main

import (
	"bufio"
	"compress/gzip"
	"fmt"
	"io"
	"log"
	"net/http"
	"os"
	"strconv"
	"strings"
	"unicode"
)

func lowerCaseWord(word string) bool {
	length := 0
	for _, c := range word {
		length++
		if !unicode.IsLetter(c) || unicode.IsUpper(c) {
			return false
		}
	}
	return length > 0 && length <= 24
}

func main() {
	if len(os.Args) != 4 {
		log.Fatal("usage: sum-ngrams <url> <output.tsv> <minimum count>")
	}
	minimum, err := strconv.ParseInt(os.Args[3], 10, 64)
	if err != nil {
		log.Fatal(err)
	}
	response, err := http.Get(os.Args[1])
	if err != nil {
		log.Fatal(err)
	}
	defer response.Body.Close()
	if response.StatusCode != http.StatusOK {
		log.Fatal(response.Status)
	}
	unzipped, err := gzip.NewReader(bufio.NewReaderSize(response.Body, 1<<20))
	if err != nil {
		log.Fatal(err)
	}
	part := os.Args[2] + ".part"
	file, err := os.Create(part)
	if err != nil {
		log.Fatal(err)
	}
	out := bufio.NewWriter(file)
	in := bufio.NewReaderSize(unzipped, 1<<20)
	for {
		// word <tab> year,count,books <tab> year,count,books ...
		line, readErr := in.ReadString('\n')
		if word, years, ok := strings.Cut(strings.TrimRight(line, "\n"), "\t"); ok && lowerCaseWord(word) {
			var total int64
			for _, entry := range strings.Split(years, "\t") {
				fields := strings.Split(entry, ",")
				if len(fields) == 3 && fields[0] >= "1950" {
					count, _ := strconv.ParseInt(fields[1], 10, 64)
					total += count
				}
			}
			if total >= minimum {
				fmt.Fprintf(out, "%s\t%d\n", word, total)
			}
		}
		if readErr == io.EOF {
			break
		}
		if readErr != nil {
			log.Fatal(readErr)
		}
	}
	if err := out.Flush(); err != nil {
		log.Fatal(err)
	}
	if err := file.Close(); err != nil {
		log.Fatal(err)
	}
	if err := os.Rename(part, os.Args[2]); err != nil {
		log.Fatal(err)
	}
}
