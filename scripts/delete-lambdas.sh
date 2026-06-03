#!/bin/bash
source config.sh

echo "Deleting Lambda functions..."

for fn in cnv-dna cnv-fractals cnv-grayscott; do
    aws lambda delete-function \
        --function-name $fn \
        --region us-east-1
    echo "Deleted $fn"
done

echo "Done."