#!/bin/bash

source config.sh

# Reboot para testar auto-arranque
aws ec2 reboot-instances --instance-ids $(cat instance.id)
echo "Rebooting instance to test web server auto-start."

sleep 5

# Esperar pelo porto 8000
while ! nc -z $(cat instance.dns) 8000; do
    echo "Waiting for $(cat instance.dns):8000..."
    sleep 1
done

# Testar com um fractal simples
echo "Sending test request..."
curl -s "http://$(cat instance.dns):8000/fractals?w=100&h=100&iterations=10" > /dev/null
echo "WebServer is up and responding!"
