#!/bin/bash
source config.sh

LAMBDA_ROLE="arn:aws:iam::$(aws sts get-caller-identity --query Account --output text):role/LabRole"
JAR="../webserver/target/webserver-1.0.0-SNAPSHOT-jar-with-dependencies.jar"

echo "Creating Lambda functions..."

aws lambda create-function \
    --function-name cnv-dna \
    --runtime java11 \
    --role $LAMBDA_ROLE \
    --handler pt.ulisboa.tecnico.cnv.dna.DnaHandler::handleRequest \
    --zip-file fileb://$JAR \
    --timeout 300 \
    --memory-size 512 \
    --region us-east-1

aws lambda create-function \
    --function-name cnv-fractals \
    --runtime java11 \
    --role $LAMBDA_ROLE \
    --handler pt.ulisboa.tecnico.cnv.fractals.FractalsHandler::handleRequest \
    --zip-file fileb://$JAR \
    --timeout 300 \
    --memory-size 512 \
    --region us-east-1

aws lambda create-function \
    --function-name cnv-grayscott \
    --runtime java11 \
    --role $LAMBDA_ROLE \
    --handler pt.ulisboa.tecnico.cnv.grayscott.GrayScottHandler::handleRequest \
    --zip-file fileb://$JAR \
    --timeout 300 \
    --memory-size 512 \
    --region us-east-1

echo "Done. Lambda functions created."