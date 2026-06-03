#!/bin/bash
source config.sh

JAR="target/webserver-1.0-SNAPSHOT.jar"

echo "Updating Lambda functions..."

for fn in cnv-dna cnv-fractals cnv-grayscott; do
    aws lambda update-function-code \
        --function-name $fn \
        --zip-file fileb://$JAR \
        --region us-east-1
    echo "Updated $fn"
done

echo "Done."