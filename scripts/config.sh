#!/bin/bash

# Este comando define o DIR como a pasta onde o config.sh está guardado
DIR="$( cd "$( dirname "${BASH_SOURCE[0]}" )" &> /dev/null && pwd )"

export PATH=$HOME/aws-cli-bin:$PATH
export AWS_DEFAULT_REGION=us-east-1
export AWS_ACCOUNT_ID=157263244531
export AWS_ACCESS_KEY_ID=AKIASJHM6VTZUCTW5M5S
export AWS_SECRET_ACCESS_KEY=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

# Caminho para o ficheiro .pem (que está na mesma pasta)
export AWS_EC2_SSH_KEYPAR_PATH="$DIR/mykeypair.pem"

# ID do Security Group
export AWS_SECURITY_GROUP=sg-0154a339642ad4da0

# Nome da Keypair (verifica na AWS se tem o .pem no nome, normalmente não tem)
export AWS_KEYPAIR_NAME="mykeypair"
